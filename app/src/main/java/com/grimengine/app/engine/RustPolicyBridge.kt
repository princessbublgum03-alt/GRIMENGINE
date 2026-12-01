package com.grimengine.app.engine

/**
 * Narrow JNI boundary for the deterministic Rust policy engine.
 * This bridge returns recommendations only; it cannot execute system commands.
 */
object RustPolicyBridge {
    enum class Profile(val code: Int) { BALANCED(0), GAMING(1), POWER_SAVER(2) }
    enum class AccessMode(val code: Int) { NON_ROOT(0), SHIZUKU(1), ROOT(2) }
    enum class ThermalLevel(val code: Int) {
        UNKNOWN(0), NOMINAL(1), LIGHT(2), MODERATE(3),
        SEVERE(4), CRITICAL(5), EMERGENCY(6), SHUTDOWN(7)
    }

    data class Decision(
        val requestedProfile: Profile,
        val recommendedProfile: Profile,
        val reasonCode: Int,
        val privilegedAdapterMayBeConsidered: Boolean,
        val performanceIncreasesAllowed: Boolean,
        val requiresConfirmation: Boolean,
        val containsHardwareWrites: Boolean
    )

    val nativeAvailable: Boolean = try {
        System.loadLibrary("grimengine_engine")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    } catch (_: SecurityException) {
        false
    }

    fun evaluate(
        requestedProfile: Profile,
        accessMode: AccessMode,
        backendAuthorized: Boolean,
        batteryPercent: Int?,
        batterySaverEnabled: Boolean,
        thermalLevel: ThermalLevel
    ): Decision? {
        if (!nativeAvailable) return null
        return runCatching {
            val encoded = nativeEvaluate(
                requestedProfile.code,
                accessMode.code,
                backendAuthorized,
                batteryPercent ?: -1,
                batterySaverEnabled,
                thermalLevel.code
            )
            val fields = encoded.split('|')
            require(fields.size == 7) { "Invalid native policy response" }
            Decision(
                requestedProfile = Profile.entries.first { it.code == fields[0].toInt() },
                recommendedProfile = Profile.entries.first { it.code == fields[1].toInt() },
                reasonCode = fields[2].toInt(),
                privilegedAdapterMayBeConsidered = fields[3] == "1",
                performanceIncreasesAllowed = fields[4] == "1",
                requiresConfirmation = fields[5] == "1",
                containsHardwareWrites = fields[6] == "1"
            )
        }.getOrNull()
    }

    @JvmStatic
    private external fun nativeEvaluate(
        requestedProfile: Int,
        accessMode: Int,
        backendAuthorized: Boolean,
        batteryPercent: Int,
        batterySaverEnabled: Boolean,
        thermalLevel: Int
    ): String
}
