package com.nickbevers.iglomusic.ui.playerconnect.qrscanner

import android.content.Context
import android.os.SystemClock
import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.nickbevers.iglomusic.connection.QrPairing
import java.util.concurrent.Executors

internal class QrCamera(private val context: Context) {
    private var release: (() -> Unit)? = null

    fun start(
        owner: LifecycleOwner,
        onSurfaceRequest: (SurfaceRequest?) -> Unit,
        onCameraBound: (Camera?) -> Unit,
        onPairing: (QrPairing) -> Unit,
        onInvalidCode: () -> Unit,
        onFailure: () -> Unit,
    ) {
        val main = ContextCompat.getMainExecutor(context)
        val providerFuture = ProcessCameraProvider.getInstance(context)
        var active = true
        release = { active = false }
        providerFuture.addListener({
            if (!active) return@addListener
            val provider = runCatching { providerFuture.get() }.getOrNull()
            if (provider == null) {
                onFailure()
                return@addListener
            }
            val preview = Preview.Builder().build().apply {
                setSurfaceProvider(main) { request ->
                    if (active) onSurfaceRequest(request) else request.willNotProvideSurface()
                }
            }
            // The TV's code is dense and often small in the frame, so the default 640x480 leaves
            // too few pixels per module. 720p gives the decoder twice as many.
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(1280, 720),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                            ),
                        )
                        .build(),
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            val worker = Executors.newSingleThreadExecutor()
            val reader = FrameReader()
            var lastDecode: Long? = null
            var lastInvalid: Long? = null
            release = {
                active = false
                analysis.clearAnalyzer()
                provider.unbind(preview, analysis)
                worker.shutdown()
                onSurfaceRequest(null)
                onCameraBound(null)
            }
            analysis.setAnalyzer(worker) { image ->
                val now = SystemClock.elapsedRealtimeNanos()
                val code = image.use {
                    val previous = lastDecode
                    if (previous != null && now - previous < DECODE_INTERVAL_NS) return@setAnalyzer
                    lastDecode = now
                    reader.read(it)
                }
                if (code != null) {
                    val pairing = QrPairing.parse(code)
                    if (pairing != null) {
                        main.execute {
                            if (!active) return@execute
                            stop()
                            onPairing(pairing)
                        }
                    } else {
                        val previous = lastInvalid
                        if (previous == null || now - previous >= INVALID_INTERVAL_NS) {
                            lastInvalid = now
                            main.execute { if (active) onInvalidCode() }
                        }
                    }
                }
            }
            val bound = runCatching {
                val selector = if (provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                    CameraSelector.DEFAULT_BACK_CAMERA
                } else CameraSelector.DEFAULT_FRONT_CAMERA
                provider.bindToLifecycle(owner, selector, preview, analysis)
            }
            bound.fold(
                onSuccess = onCameraBound,
                onFailure = {
                    stop()
                    onFailure()
                },
            )
        }, main)
    }

    fun stop() {
        val close = release
        release = null
        close?.invoke()
    }

    private companion object {
        const val DECODE_INTERVAL_NS = 150_000_000L
        const val INVALID_INTERVAL_NS = 3_000_000_000L
    }

    private class FrameReader {
        private val reader = QRCodeReader()
        private companion object {
            val HINTS = mapOf(
                DecodeHintType.TRY_HARDER to true,
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            )
        }
        private var pixels = ByteArray(0)

        fun read(image: ImageProxy): String? {
            val width = image.width
            val height = image.height
            val plane = image.planes[0]
            val buffer = plane.buffer
            val start = buffer.position()
            if (pixels.size != width * height) pixels = ByteArray(width * height)
            for (row in 0 until height) {
                buffer.position(start + row * plane.rowStride)
                buffer.get(pixels, row * width, width)
            }
            val luminance = PlanarYUVLuminanceSource(pixels, width, height, 0, 0, width, height, false)
            return try {
                reader.decode(BinaryBitmap(HybridBinarizer(luminance)), HINTS).text
            } catch (_: ReaderException) {
                null
            }
        }
    }
}
