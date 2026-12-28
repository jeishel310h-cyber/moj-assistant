package com.moj.assistant

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.TextureView
import kotlin.math.max

/** Live camera shown behind the assistant screen. Nothing is recorded or sent anywhere. */
class CameraPreview(context: Context) : TextureView(context), TextureView.SurfaceTextureListener {
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var wanted: Int? = null
    private var generation = 0
    private val handler = Handler(Looper.getMainLooper())

    init {
        surfaceTextureListener = this
    }

    fun show(facing: Int?) {
        close()
        wanted = facing
        visibility = if (facing == null) INVISIBLE else VISIBLE
        if (facing != null && isAvailable) open(facing)
    }

    fun close() {
        generation++
        session?.close()
        device?.close()
        session = null
        device = null
    }

    @SuppressLint("MissingPermission")
    private fun open(facing: Int) {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val mine = ++generation
        try {
            val id = manager.cameraIdList.firstOrNull {
                manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == facing
            } ?: return
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (mine != generation) return camera.close()
                    device = camera
                    start(camera, mine)
                }

                override fun onDisconnected(camera: CameraDevice) = camera.close()
                override fun onError(camera: CameraDevice, error: Int) = camera.close()
            }, handler)
        } catch (e: Exception) {
            device = null
        }
    }

    @Suppress("DEPRECATION")
    private fun start(camera: CameraDevice, mine: Int) {
        val texture = surfaceTexture ?: return
        texture.setDefaultBufferSize(1280, 720)
        crop()
        val surface = Surface(texture)
        try {
            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            request.addTarget(surface)
            camera.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (mine != generation) return
                    session = s
                    try {
                        s.setRepeatingRequest(request.build(), null, handler)
                    } catch (e: Exception) {
                        session = null
                    }
                }

                override fun onConfigureFailed(s: CameraCaptureSession) {}
            }, handler)
        } catch (e: Exception) {
            session = null
        }
    }

    private fun crop() {
        if (width == 0 || height == 0) return
        val scale = max(width / 720f, height / 1280f)
        val matrix = Matrix()
        matrix.setScale(720f * scale / width, 1280f * scale / height, width / 2f, height / 2f)
        setTransform(matrix)
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        wanted?.let { open(it) }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = crop()
    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        close()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
}
