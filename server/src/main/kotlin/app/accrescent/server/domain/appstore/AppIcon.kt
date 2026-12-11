// SPDX-FileCopyrightText: © 2026 Logan Magee
//
// SPDX-License-Identifier: AGPL-3.0-only

package app.accrescent.server.domain.appstore

import app.accrescent.server.core.Error
import app.accrescent.server.core.ThrowableError
import app.accrescent.server.core.causedBy
import arrow.core.Either
import arrow.core.left
import arrow.core.right
import java.io.IOException
import java.nio.file.Path
import javax.imageio.IIOException
import javax.imageio.ImageIO
import javax.imageio.stream.FileImageInputStream

private const val PNG_FORMAT_NAME = "png"

private const val REQUIRED_WIDTH = 512
private const val REQUIRED_HEIGHT = 512

/**
 * A valid app icon to be displayed in the store.
 *
 * App icons are PNGs exactly 512 x 512 pixels in size.
 */
class AppIcon private constructor() {
    companion object {
        /**
         * Parses an app icon from a file on the local filesystem.
         *
         * @param path the path to read the icon from.
         */
        fun parse(path: Path): Either<AppIconParseError, AppIcon> {
            val reader = ImageIO.getImageReadersByFormatName(PNG_FORMAT_NAME).next()

            return try {
                FileImageInputStream(path.toFile()).use { input ->
                    reader.setInput(input, true, true)
                    val width = reader.getWidth(0)
                    val height = reader.getHeight(0)
                    if (width != REQUIRED_WIDTH || height != REQUIRED_HEIGHT) {
                        AppIconParseError.InvalidDimensions(width, height).left()
                    } else {
                        reader.read(0)
                        AppIcon().right()
                    }
                }
            } catch (e: IIOException) {
                AppIconParseError.InvalidPng().causedBy(ThrowableError(e)).left()
            } catch (e: IOException) {
                AppIconParseError.Io().causedBy(ThrowableError(e)).left()
            } finally {
                reader.dispose()
            }
        }
    }
}

/**
 * An error which can occur when parsing an [AppIcon].
 */
sealed class AppIconParseError : Error() {
    /**
     * An I/O error occurred while parsing the icon file.
     */
    class Io : AppIconParseError() {
        override val message = "failed to open or close icon file"
    }

    /**
     * The icon is not a valid PNG image.
     */
    class InvalidPng : AppIconParseError() {
        override val message = "icon is not a valid PNG image"
    }

    /**
     * The icon does not have the required dimensions.
     *
     * @param width the icon's width in pixels.
     * @param height the icon's height in pixels.
     */
    class InvalidDimensions(width: Int, height: Int) : AppIconParseError() {
        override val message =
            "expected icon dimensions of ${REQUIRED_WIDTH}x$REQUIRED_HEIGHT, but they were " +
                    "${width}x$height"
    }
}
