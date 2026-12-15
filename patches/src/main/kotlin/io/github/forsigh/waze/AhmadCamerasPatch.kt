package io.github.forsigh.waze

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.booleanOption
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import io.github.forsigh.waze.WazeConstants.COMPATIBILITY_WAZE_529

/**
 * Ahmad Cameras — shows Waze's native speed cameras as cards on phone and Android Auto,
 * with type, your speed vs limit, precision and distance, just like Radarbot's cards.
 *
 * The card pipeline (CarCard, AppManager.showAlert wrap) is shipped by RadarbotPatch via
 * the audio-apps extension. This patch only wires Waze's own camera alerts into it.
 *
 * Toggle: Settings > Forsigh Patches > Ahmad Cameras
 */
private const val CAR_CARD = "Lio/github/forsigh/waze/extension/audioapps/radars/CarCard;"
private const val WAZE_CAMERAS = "Lio/github/forsigh/waze/extension/audioapps/radars/WazeCameras;"
private const val SETTINGS = "Lio/github/forsigh/waze/extension/audioapps/settings/ForsighSettings;"
private const val TAKEOVER_ARBITER = "Lcom/waze/ap/b/j;"

@Suppress("unused")
val ahmadCamerasPatch = bytecodePatch(
    name = "Ahmad Cameras",
    description = "Shows Waze's own speed cameras as cards on phone and Android Auto: type, " +
        "your speed against the limit, position precision and distance. Uses the same card UI " +
        "as Radarbot cameras. Toggle in Forsigh Patches.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_WAZE_529)
    category("Map & Alerts")

    // Needs the settings panel (for the toggle) and the extension dex (CarCard, WazeCameras).
    dependsOn(forsighSettingsPatch)
    // RadarbotPatch ships the extension and hooks CarCard/AppManager. We only need its
    // CarCard.* and WazeCameras.* entry points, so we depend on it implicitly via the
    // shared extension. If RadarbotPatch is not selected, the extension still ships
    // (forsighSettingsPatch extendsWith the same .mpe), so the classes exist.

    val enabled by booleanOption(
        "ahmadCameras", true,
        title = "Ahmad Cameras",
        description = "Show Waze's native speed cameras as alert cards (phone + Android Auto).",
    )

    execute {
        markPresent("ahmad-cameras")
        if (enabled != true) {
            println("ahmadCamerasPatch: disabled by user setting")
            return@execute
        }

        // Hook the banner arbiter where Waze picks the highest-priority alert.
        // The arbiter receives a List of candidate alerts; we filter for camera/enforcement
        // types and push them to CarCard.alertShown() so they appear as cards.
        hookBannerArbiterForWazeCameras()

        println("ahmadCamerasPatch: Waze camera alerts wired into card pipeline")
    }
}

/**
 * Finds the banner arbiter method (logs "Highest alert priority: ") and inserts a call
 * to our handler before it returns the chosen alert. The handler filters the candidate
 * list for camera/enforcement alerts and feeds each to CarCard.alertShown().
 */
private fun BytecodePatchContext.hookBannerArbiterForWazeCameras() {
    val marker = "Highest alert priority: "
    val arbiter = mutableClassDefBy(TAKEOVER_ARBITER).methods.singleOrNull { m ->
        m.implementation?.instructions?.any {
            (it as? ReferenceInstruction)?.reference?.toString() == marker
        } == true
    } ?: throw PatchException("ahmadCamerasPatch: no banner arbiter logging \"$marker\"")

    if (arbiter.parameterTypes.getOrNull(1) != "Ljava/util/List;") {
        throw PatchException("ahmadCamerasPatch: banner arbiter takes ${arbiter.parameterTypes}")
    }

    // The method returns the chosen alert (Object). We insert at the very start so we
    // see the full candidate list before Waze picks one.
    arbiter.addInstructions(
        0,
        """
            invoke-static {p1}, $WAZE_CAMERAS->onWazeCameras(Ljava/util/List;)V
        """.trimIndent(),
    )
    println("ahmadCamerasPatch: hooked banner arbiter for Waze camera cards")
}

/**
 * Extension-side additions needed in `extensions/waze/audio-apps`:
 *
 * In WazeCameras.kt, add:
 *
 * ```kotlin
 * // Called from the banner arbiter with the full candidate alert list.
 * // Filters for camera/enforcement alerts and pushes each to CarCard.alertShown().
 * @JvmStatic
 * fun onWazeCameras(alerts: List<Any>) {
 *     if (!ForsighSettings.ahmadCamerasEnabled) return
 *     for (alert in alerts) {
 *         if (isCameraOrEnforcementAlert(alert)) {
 *             // Convert Waze alert to Android Auto Alert model and show
 *             CarCard.alertShown(alert)
 *         }
 *     }
 * }
 *
 * private fun isCameraOrEnforcementAlert(alert: Any): Boolean {
 *     // Check alert type/class name for camera, speed camera, enforcement, police, etc.
 *     // Implementation depends on Waze's internal alert class structure.
 *     val cls = alert.javaClass.simpleName.lowercase()
 *     return cls.contains("camera") || cls.contains("enforcement") || cls.contains("police")
 * }
 * ```
 *
 * In ForsighSettings.kt, add:
 *
 * ```kotlin
 * var ahmadCamerasEnabled: Boolean
 *     get() = prefs.getBoolean("ahmad_cameras_on", true)
 *     set(v) { prefs.edit().putBoolean("ahmad_cameras_on", v).apply() }
 * ```
 *
 * In the settings panel (SettingsFragment/Prefs XML), add a SwitchPreference with
 * key "ahmad_cameras_on" under the Forsigh Patches screen.
 */