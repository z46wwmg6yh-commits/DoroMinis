package com.openminis.app.artifacts

/**
 * Minimal type dependency of ArtifactPathPolicy, extracted from rikka-ubuntu's
 * ArtifactModels.kt without importing the artifact repository, persistence or UI.
 * Project-relative paths are <projectId>/<file> under the global projects root.
 */
enum class ArtifactRootKind(val wire: String) {
    SESSION_WORKSPACE("SESSION_WORKSPACE"),
    PROJECT_ROOT("PROJECT_ROOT");

    companion object {
        fun fromWire(raw: String?): ArtifactRootKind =
            when (raw?.trim()?.uppercase()) {
                "PROJECT_ROOT" -> PROJECT_ROOT
                else -> SESSION_WORKSPACE
            }
    }
}
