// SPDX-FileCopyrightText: © 2026 Logan Magee
//
// SPDX-License-Identifier: AGPL-3.0-only

package app.accrescent.server.domain.ports.driven.datastore2

/**
 * The result of processing an app draft icon upload.
 */
enum class AppDraftIconUploadResult {
    /**
     * The upload was a valid icon and became the app draft's icon.
     */
    SUCCEEDED,

    /**
     * The upload was not a valid PNG image.
     */
    INVALID_PNG,

    /**
     * The upload was a valid PNG image without the required dimensions.
     */
    INVALID_IMAGE_DIMENSIONS,
}
