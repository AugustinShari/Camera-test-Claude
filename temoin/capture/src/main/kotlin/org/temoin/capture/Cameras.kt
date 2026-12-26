package org.temoin.capture

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.MediaCodec
import android.util.Range
import android.util.Size

enum class Facing { BACK, FRONT }

/** Une caméra du téléphone et la taille d'image retenue. */
class CameraInfo(
    val id: String, val facing: Facing, val size: Size, val characteristics: CameraCharacteristics,
    /** Image de la copie légère, de mêmes proportions si possible. Null : cette caméra n'en propose pas. */
    val lightSize: Size? = null,
) {
    val sensor: Int = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90

    /** Trente images par seconde fixes si la caméra le permet, sinon ce qui s'en approche le plus. */
    val rate: Range<Int> = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
        .filter { it.upper == 30 }.maxByOrNull { it.lower } ?: Range(30, 30)

    override fun toString() = "$facing (n° $id), $size et $lightSize, capteur à $sensor°, $rate images/s, niveau " +
        characteristics.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
}

/** Choix des caméras : la première de chaque côté, en 1080p ou moins, au format 16:9 si possible. */
class Cameras(context: Context) {
    private val manager = context.getSystemService(CameraManager::class.java)

    /** Null si ce téléphone n'a pas de caméra de ce côté. */
    fun find(facing: Facing): CameraInfo? {
        val wanted = when (facing) {
            Facing.FRONT -> CameraCharacteristics.LENS_FACING_FRONT
            Facing.BACK -> CameraCharacteristics.LENS_FACING_BACK
        }
        for (id in manager.cameraIdList) {
            val c = manager.getCameraCharacteristics(id)
            if (c.get(CameraCharacteristics.LENS_FACING) != wanted) continue
            val size = size(c)
            return CameraInfo(id, facing, size, c, lightSize(sizes(c), size))
        }
        return null
    }

    private fun sizes(c: CameraCharacteristics): List<Size> =
        c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(MediaCodec::class.java).orEmpty().toList()

    /**
     * 640 points de large au plus : environ 0,8 Mbit/s avec le son, huit fois moins que la haute qualité. Les mêmes
     * proportions si possible ; sinon l'image cadre un peu autrement, ce qui vaut mieux que rien.
     */
    private fun lightSize(all: List<Size>, size: Size): Size? = all.filter { it.width in 320..640 }
        .maxWithOrNull(compareBy({ it.width * size.height == it.height * size.width }, { it.width * it.height }))

    private fun size(c: CameraCharacteristics): Size {
        val all = sizes(c).filter { it.width <= 1920 && it.height <= 1080 }
        return all.filter { it.width * 9 == it.height * 16 }.maxByOrNull { it.width }
            ?: all.maxByOrNull { it.width * it.height }
            ?: Size(1280, 720)
    }
}
