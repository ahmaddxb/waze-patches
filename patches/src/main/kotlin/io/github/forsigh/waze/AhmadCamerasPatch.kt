package io.github.forsigh.waze

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import io.github.forsigh.waze.WazeConstants.COMPATIBILITY_WAZE_529

/**
 * Ahmad Cameras — shows Waze's own speed-camera announcements as cards on phone and Android Auto.
 *
 * The banner arbiter hands us every alert Waze weighs; each CAMERA one is matched to the Radarbot
 * camera at the same route distance (the same data the map icons use) to get its type and limit,
 * then shown with the driver's current speed. The Radarbot feed supplies the database and the live
 * location/speed, so this patch needs no separate download.
 *
 * Toggle: Settings > Forsigh Patches > Ahmad Cameras. When it is on, Radarbot's own card stays
 * quiet so the two never duplicate; map icons still work.
 */
private const val WAZE_CAMERAS = "Lio/github/forsigh/waze/extension/audioapps/radars/WazeCameras;"
private const val RADARS = "Lio/github/forsigh/waze/extension/audioapps/radars/Radars;"
private const val TAKEOVER_ARBITER = "Lcom/waze/ap/b/j;"

@Suppress("unused")
val ahmadCamerasPatch = bytecodePatch(
    name = "Ahmad Cameras",
    description = "Shows Waze's own speed cameras as cards on phone and Android Auto: type, your " +
        "speed against the limit, and distance. Uses the Radarbot camera database for type/limit " +
        "and the live speed. Toggle in Forsigh Patches.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_WAZE_529)
    category("Map & Alerts")

    // The extension dex (CarCard, WazeCameras, Radars) ships with the settings patch.
    dependsOn(forsighSettingsPatch)

    execute {
        markPresent("ahmad-cameras")

        // Hook the banner arbiter Waze uses to pick its top alert. It gets the full candidate
        // list; we filter for camera announcements and show the ones in range.
        val marker = "Highest alert priority: "
        val arbiter = mutableClassDefBy(TAKEOVER_ARBITER).methods.singleOrNull { m ->
            m.implementation?.instructions?.any {
                (it as? ReferenceInstruction)?.reference?.toString() == marker
            } == true
        } ?: throw PatchException("ahmadCamerasPatch: no banner arbiter logging \"$marker\"")
        if (arbiter.parameterTypes.getOrNull(1) != "Ljava/util/List;") {
            throw PatchException("ahmadCamerasPatch: banner arbiter takes ${arbiter.parameterTypes}")
        }
        arbiter.addInstructions(
            0,
            """
                invoke-static {p1}, $WAZE_CAMERAS->onWazeCameraAlerts(Ljava/util/List;)V
            """.trimIndent(),
        )

        // Keep the engine alive so cards have a fresh speed and the camera database is loaded.
        // startNow() starts when either feed is on.
        val main = mutableClassDefBy("Lcom/waze/MainActivity;")
        val onCreate = main.methods.singleOrNull { method ->
            method.name == "onCreate" &&
                method.parameterTypes.singleOrNull() == "Landroid/os/Bundle;" &&
                method.returnType == "V" &&
                method.implementation != null
        } ?: throw PatchException("ahmadCamerasPatch: MainActivity.onCreate not found")
        onCreate.addInstructions(0, "invoke-static {}, $RADARS->startNow()V")

        println("ahmadCamerasPatch: Waze camera cards hooked")
    }
}