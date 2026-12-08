// SPDX-FileCopyrightText: © 2026 Logan Magee
//
// SPDX-License-Identifier: AGPL-3.0-only

package app.accrescent.server

import app.accrescent.server.adapters.driven.cfgloader.SmallRyeConfigLoader
import app.accrescent.server.adapters.driven.datastore2.vertx.MemoryDataStore
import app.accrescent.server.adapters.driven.datastore2.vertx.PostgresqlDataStore
import app.accrescent.server.adapters.driven.randomsource.SecureRandomSource
import app.accrescent.server.adapters.driven.secretvault.SecretManagerSecretVault
import app.accrescent.server.adapters.driven.timestampsource.SystemTimestampSource
import app.accrescent.server.adapters.driving.api.vertx.ApiVerticle
import app.accrescent.server.domain.IdGenerator
import app.accrescent.server.domain.api.authn.AuthenticationApiImpl
import app.accrescent.server.domain.api.console2.ConsoleApiImpl
import app.accrescent.server.domain.config.DataStoreConfig
import arrow.core.getOrElse
import io.netty.util.NetUtil
import io.vertx.core.DeploymentOptions
import io.vertx.core.Vertx
import io.vertx.core.VertxOptions
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import java.lang.invoke.MethodHandles
import java.lang.management.ManagementFactory
import java.net.InetSocketAddress
import java.util.function.Supplier
import kotlin.system.exitProcess
import kotlin.time.Duration.Companion.milliseconds

private const val SECRET_MANAGER_VAULT_NAME = "secret-manager"
private const val VERSION = "0.16.0"

// Declared at the top level so that log messages show the correct class
private val logger = LoggerFactory.getLogger(MethodHandles.lookup().lookupClass())

// Use runBlocking rather than a `suspend main` so that main() resumes on the main thread instead of
// whichever thread ran the last suspending call, e.g., a virtual thread from runOnVirtualThread
fun main() = runBlocking {
    // Load configuration
    val config = SecretManagerSecretVault()
        .use { SmallRyeConfigLoader(mapOf(SECRET_MANAGER_VAULT_NAME to it)).loadConfig() }
        .getOrElse {
            logger.error("Failed to load configuration: {}", it)
            exitProcess(1)
        }

    // Set up the data store
    val vertx = Vertx.vertx()
    val [dataStore, closeDataStore] = when (val dataStoreConfig = config.dataStore) {
        DataStoreConfig.Memory -> MemoryDataStore(vertx).let { it to it::close }
        is DataStoreConfig.Postgresql ->
            PostgresqlDataStore(vertx, dataStoreConfig).let { it to it::close }
    }
    dataStore.migrateToHead().getOrElse {
        logger.error("Failed migrating database to latest schema: {}", it)
        exitProcess(1)
    }

    // Set up the domain APIs
    val randomSource = SecureRandomSource()
    val timestampSource = SystemTimestampSource()
    val authenticationApi = AuthenticationApiImpl(
        dataStore = dataStore,
        idGenerator = IdGenerator(randomSource),
        sessionLifetime = config.authn.session.lifetime,
        timestampSource = timestampSource,
    )
    val consoleApi = ConsoleApiImpl(
        dataStore = dataStore,
        idGenerator = IdGenerator(randomSource),
        timestampSource = timestampSource,
        adminExternalUserId = config.authz.adminExternalUserId,
    )

    // Start the HTTP server
    val deployment = vertx.deployVerticle(
        Supplier {
            ApiVerticle(
                serverConfig = config.server,
                authnConfig = config.authn,
                authenticationApi = authenticationApi,
                consoleApi = consoleApi,
                randomSource = randomSource,
            )
        },
        // The default is to use only one of the event loops, so ensure we use all of them
        DeploymentOptions().setInstances(VertxOptions.DEFAULT_EVENT_LOOP_POOL_SIZE),
    )
    val deploymentId = deployment.otherwiseEmpty().await() ?: run {
        logger.error("Failed to start the server", deployment.cause())
        exitProcess(1)
    }

    // Register a shutdown hook for graceful shutdown
    try {
        Runtime.getRuntime().addShutdownHook(
            Thread {
                logger.info("Shutting down the server")

                val undeploy = vertx.undeploy(deploymentId)
                undeploy.otherwiseEmpty().await()
                if (undeploy.failed()) {
                    logger.error("Failed to stop the HTTP server cleanly", undeploy.cause())
                }

                closeDataStore().getOrElse {
                    logger.error("Failed to close the data store cleanly: {}", it)
                }

                val close = vertx.close()
                close.otherwiseEmpty().await()
                if (close.failed()) {
                    logger.error("Failed to close Vert.x cleanly", close.cause())
                }

                logger.info("Server shut down")
            },
        )
    } catch (_: IllegalStateException) {
        // The JVM is already shutting down, so there's nothing for us to do
        return@runBlocking
    }

    logger.info(
        "Accrescent server {} started on {} in {}",
        VERSION,
        InetSocketAddress(config.server.address, config.server.port.value.toInt())
            .let(NetUtil::toSocketAddressString),
        ManagementFactory.getRuntimeMXBean().uptime.milliseconds,
    )
}
