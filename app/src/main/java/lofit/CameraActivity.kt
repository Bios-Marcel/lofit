package lofit

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.TorchState
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import com.google.android.material.button.MaterialButton
import java.io.File

internal abstract class CameraActivity : AppCompatActivity() {
    protected val ui by lazy { LofitViews(this, ExercisePictures(this)) { BiologicalGender.MALE } }
    protected val preview by lazy {
        PreviewView(this).apply {
            contentDescription = "Camera preview"
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    protected val shutter by lazy {
        ui.actionButton("Take photo", action = ::takePhoto).apply { isEnabled = false }
    }
    protected val switchCamera by lazy {
        ui.smallButton("Switch camera", ::switchLens).apply { visibility = View.GONE }
    }
    protected var torch: MaterialButton? = null
    protected var controller: LifecycleCameraController? = null
        private set

    protected var useFront = false
        private set

    private var allowZoom = true
    private var takingPhoto = false

    protected abstract fun takePhoto()

    protected open val frameAnalyzer: ImageAnalysis.Analyzer? = null

    protected open fun onLensReady(camera: LifecycleCameraController) = Unit

    private val requestCamera =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else fail("Allow camera access to take a photo")
        }

    protected fun installCamera(
        layout: View,
        savedInstanceState: Bundle?,
        preferFront: Boolean = false,
        zoom: Boolean = true,
    ) {
        useFront = savedInstanceState?.getBoolean("useFront") ?: preferFront
        allowZoom = zoom
        setInsetContent(layout)
        preview.previewStreamState.observe(this) { updateShutter() }

        if (
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else if (savedInstanceState == null) {
            requestCamera.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("useFront", useFront)
        super.onSaveInstanceState(outState)
    }

    private fun startCamera() {
        if (isFinishing || controller != null) return
        val camera =
            LifecycleCameraController(this).apply {
                val analyzer = frameAnalyzer
                if (analyzer == null) setEnabledUseCases(CameraController.IMAGE_CAPTURE)
                else {
                    setEnabledUseCases(
                        CameraController.IMAGE_CAPTURE or CameraController.IMAGE_ANALYSIS
                    )
                    setImageAnalysisAnalyzer(mainExecutor, analyzer)
                }
                isPinchToZoomEnabled = allowZoom
                setImageCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            }
        controller = camera
        camera.torchState.observe(this) { state ->
            torch?.text = if (state == TorchState.ON) "Light off" else "Light on"
        }
        val initialization = camera.initializationFuture
        initialization.addListener(
            {
                if (isFinishing || isDestroyed) return@addListener
                preview.doOnLayout {
                    runCatching {
                        initialization.get()
                        val rear = camera.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
                        val front = camera.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
                        check(rear || front)
                        useFront = front && (useFront || !rear)
                        camera.cameraSelector = lens(useFront)
                        preview.controller = camera
                        bindLens(camera) { camera.bindToLifecycle(this) }
                        updateLight(camera)
                        switchCamera.visibility = if (front && rear) View.VISIBLE else View.GONE
                    }
                        .onFailure { fail("Could not open camera") }
                }
            },
            mainExecutor,
        )
    }

    private fun lens(front: Boolean) =
        if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA

    private fun bindLens(camera: LifecycleCameraController, bind: () -> Unit) {
        try {
            bind()
        } catch (error: IllegalStateException) {
            // Some lenses cannot stream analysis alongside preview and full-resolution capture.
            if (!camera.isImageAnalysisEnabled) throw error
            camera.setEnabledUseCases(CameraController.IMAGE_CAPTURE)
            bind()
        }
        onLensReady(camera)
    }

    private fun updateLight(camera: CameraController) {
        torch?.visibility =
            if (camera.cameraInfo?.hasFlashUnit() == true) View.VISIBLE else View.GONE
    }

    private fun switchLens() {
        val camera = controller ?: return
        shutter.isEnabled = false
        runCatching { bindLens(camera) { camera.cameraSelector = lens(!useFront) } }
            .onSuccess {
                useFront = !useFront
                updateLight(camera)
            }
            .onFailure {
                Toast.makeText(this, "Could not switch camera", Toast.LENGTH_SHORT).show()
                updateShutter()
            }
    }

    private fun updateShutter() {
        shutter.isEnabled =
            !takingPhoto && preview.previewStreamState.value == PreviewView.StreamState.STREAMING
    }

    protected fun setBusy(busy: Boolean, label: String = "Take photo") {
        takingPhoto = busy
        shutter.text = label
        updateShutter()
        switchCamera.isEnabled = !busy
        torch?.isEnabled = !busy
    }

    protected fun capture(directory: File?, done: (File?) -> Unit) {
        val camera = controller ?: return done(null)
        val file = runCatching {
            File.createTempFile("camera-", ".jpg", directory)
        }
            .getOrElse {
                return done(null)
            }
        fun failed() {
            file.delete()
            done(null)
        }
        runCatching {
            camera.takePicture(
                ImageCapture.OutputFileOptions.Builder(file).build(),
                mainExecutor,
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(result: ImageCapture.OutputFileResults) = done(file)

                    override fun onError(error: ImageCaptureException) = failed()
                },
            )
        }
            .onFailure { failed() }
    }

    private fun fail(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        finish()
    }
}

internal fun AppCompatActivity.setInsetContent(layout: View, includeIme: Boolean = false) {
    ViewCompat.setOnApplyWindowInsetsListener(layout) { view, insets ->
        val bars =
            insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    (if (includeIme) WindowInsetsCompat.Type.ime() else 0)
            )
        view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        insets
    }
    setContentView(layout)
}
