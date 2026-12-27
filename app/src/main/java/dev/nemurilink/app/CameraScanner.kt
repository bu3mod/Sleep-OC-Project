package dev.nemurilink.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import android.view.TextureView

/**
 * Minimal Camera2 live preview for QR / paper-sheet reading.
 * CAMERA permission is requested by the Activity only when the user
 * taps a scan button; frames never leave the device (no INTERNET).
 * The latest YUV frame's Y plane is kept as a GrayImage for decoding
 * (QR auto-decode) and for the OMR "capture" button.
 */
class CameraScanner(
    private val context: Context,
    private val textureView: TextureView,
    private val onFrame: (GrayImage) -> Unit,
    private val onError: (String) -> Unit
) {
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    @Volatile var latestFrame: GrayImage? = null
        private set
    @Volatile private var running = false

    fun start() {
        if (running) return
        running = true
        thread = HandlerThread("nemuri-camera").apply { start() }
        handler = Handler(thread!!.looper)
        if (textureView.isAvailable) {
            openCamera()
        } else {
            textureView.surfaceTextureListener =
                object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(
                        surface: SurfaceTexture, width: Int, height: Int
                    ) = openCamera()
                    override fun onSurfaceTextureSizeChanged(
                        surface: SurfaceTexture, width: Int, height: Int
                    ) {}
                    override fun onSurfaceTextureDestroyed(
                        surface: SurfaceTexture
                    ): Boolean = true
                    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
                }
        }
    }

    fun stop() {
        running = false
        runCatching { session?.close() }
        runCatching { camera?.close() }
        runCatching { reader?.close() }
        session = null; camera = null; reader = null
        thread?.quitSafely()
        thread = null; handler = null
    }

    @SuppressLint("MissingPermission") // Activity requests CAMERA first
    private fun openCamera() {
        if (!running) return
        try {
            val manager = context.getSystemService(Context.CAMERA_SERVICE)
                as CameraManager
            val cameraId = manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_BACK
            } ?: manager.cameraIdList.firstOrNull()
            ?: run { onError("カメラが見つかりません"); return }
            val characteristics = manager.getCameraCharacteristics(cameraId)
            val map = characteristics.get(
                CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP
            )
            val sizes = map?.getOutputSizes(ImageFormat.YUV_420_888)
                ?.toList() ?: listOf(Size(1280, 720))
            // Prefer ~1280x720..1920x1080: enough for corner QR + cells.
            val size = sizes.filter { it.width in 960..1920 }
                .minByOrNull { kotlin.math.abs(it.width - 1600) }
                ?: sizes.maxByOrNull { it.width } ?: Size(1280, 720)

            reader = ImageReader.newInstance(
                size.width, size.height, ImageFormat.YUV_420_888, 2
            )
            reader!!.setOnImageAvailableListener({ r ->
                val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    val plane = image.planes[0]
                    val buffer = plane.buffer
                    val rowStride = plane.rowStride
                    val pixelStride = plane.pixelStride
                    val lum = IntArray(image.width * image.height)
                    val row = ByteArray(rowStride)
                    for (y in 0 until image.height) {
                        buffer.position(y * rowStride)
                        val len = minOf(rowStride, buffer.remaining())
                        buffer.get(row, 0, len)
                        for (x in 0 until image.width) {
                            lum[y * image.width + x] =
                                row[x * pixelStride].toInt() and 0xFF
                        }
                    }
                    val gray = GrayImage(image.width, image.height, lum)
                    latestFrame = gray
                    onFrame(gray)
                } catch (e: Exception) {
                    // drop frame
                } finally {
                    image.close()
                }
            }, handler)

            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    camera = device
                    createSession(device, size)
                }
                override fun onDisconnected(device: CameraDevice) {
                    device.close()
                }
                override fun onError(device: CameraDevice, error: Int) {
                    device.close()
                    onError("カメラエラー ($error)")
                }
            }, handler)
        } catch (e: Exception) {
            onError("カメラを開けません: ${e.message}")
        }
    }

    private fun createSession(device: CameraDevice, size: Size) {
        try {
            val texture = textureView.surfaceTexture ?: return
            texture.setDefaultBufferSize(size.width, size.height)
            val previewSurface = Surface(texture)
            val readerSurface = reader!!.surface
            @Suppress("DEPRECATION")
            device.createCaptureSession(
                listOf(previewSurface, readerSurface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        session = s
                        val request = device.createCaptureRequest(
                            CameraDevice.TEMPLATE_PREVIEW
                        ).apply {
                            addTarget(previewSurface)
                            addTarget(readerSurface)
                            set(
                                CaptureRequest.CONTROL_AF_MODE,
                                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                            )
                        }.build()
                        runCatching { s.setRepeatingRequest(request, null, handler) }
                    }
                    override fun onConfigureFailed(s: CameraCaptureSession) {
                        onError("カメラセッションを開始できません")
                    }
                }, handler
            )
        } catch (e: Exception) {
            onError("カメラセッションエラー: ${e.message}")
        }
    }
}
