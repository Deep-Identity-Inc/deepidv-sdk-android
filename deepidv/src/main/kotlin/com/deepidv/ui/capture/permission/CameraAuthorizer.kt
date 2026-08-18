package com.deepidv.ui.capture.permission

/** What the platform currently says about camera access. */
internal enum class CameraAuthorizationStatus {
    /** Access is granted; the camera can be opened. */
    AUTHORIZED,

    /** Access was refused, or is blocked by policy. Asking again will not help. */
    DENIED,

    /** Nothing has been decided yet — the person has not been asked. */
    NOT_DETERMINED,
}

/**
 * The permission check, behind an interface.
 *
 * A capture model has to know whether it may open the camera, and asking is an
 * Activity-scoped operation. Putting both behind two methods keeps the model
 * itself free of any Android type and lets a test grant or refuse access without
 * a launcher.
 */
internal interface CameraAuthorizer {
    /** The current state, read without prompting. */
    fun status(): CameraAuthorizationStatus

    /** Prompts, suspending until there is an answer. Returns whether it was granted. */
    suspend fun request(): Boolean
}

/** Always says yes. The default for tests and previews, which have no camera to guard. */
internal object AlwaysAuthorizedCamera : CameraAuthorizer {
    override fun status(): CameraAuthorizationStatus = CameraAuthorizationStatus.AUTHORIZED
    override suspend fun request(): Boolean = true
}
