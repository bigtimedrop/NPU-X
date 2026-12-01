package com.npux.app

import android.app.Activity
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Button
import android.widget.LinearLayout
import android.content.pm.PackageManager
import android.os.Build
import java.io.File

data class NnapiDevice(
    val name: String,
    val type: Int,
    val version: String,
    val featureLevel: Int,
    val nnapiIndex: Int,
) {
    fun getTypeName(): String = when (type) {
        1 -> "UNKNOWN"
        2 -> "CPU"
        3 -> "GPU"
        4 -> "ACCELERATOR (NPU/DSP)"
        else -> "OTHER ($type)"
    }
}

class MainActivity : Activity() {

    private external fun getNnapiDevices(): Array<NnapiDevice>
    private external fun runNnapiInference(deviceIndex: Int): String

    companion object {
        private var isNativeLoaded = false
        init {
            try {
                System.loadLibrary("nnapi_devices")
                isNativeLoaded = true
            } catch (e: UnsatisfiedLinkError) {
                isNativeLoaded = false
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val hasNnapi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1
        val hasVulkan = packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION)

        val openCLPaths = arrayOf(
            "/system/vendor/lib64/libOpenCL.so",
            "/vendor/lib64/libOpenCL.so",
            "/system/lib64/libOpenCL.so",
            "/system/vendor/lib/libOpenCL.so"
        )
        val hasOpenCL = openCLPaths.any { File(it).exists() }

        val scrollView = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val text = TextView(this)
        content.addView(Button(this).apply {
            this.text = "Abrir teste de LLM local (LiteRT-LM)"
            setOnClickListener {
                startActivity(android.content.Intent(this@MainActivity, LocalLlmActivity::class.java))
            }
        })
        content.addView(text)
        scrollView.addView(content)

        val qnnPaths = arrayOf(
            "/vendor/lib64/libQnnHtpStub.so",
            "/vendor/lib64/libQnnHtpAltPrepStub.so",
            "/vendor/lib64/libadsprpc.so",
            "/vendor/lib64/libQnnCpu.so",
            "/vendor/lib64/libQnnHtp.so"
        )
        val hasQnn = qnnPaths.any { File(it).exists() }

        val snpePaths = arrayOf(
            "/vendor/lib64/libSNPE.so",
            "/system/vendor/lib64/libSNPE.so"
        )
        val hasSnpe = snpePaths.any { File(it).exists() }

        val dspPaths = arrayOf(
            "/dev/subsys_adsp",
            "/dev/cdsp1",
            "/vendor/dsp/cdsp",
            "/system/vendor/dsp/cdsp"
        )
        val hasDsp = dspPaths.any { File(it).exists() }

        val platform = getSystemProperty("ro.board.platform")

        val header = """
            NPU-X
            Qualcomm AI / NPU Diagnostic
            Device:
             Model: ${Build.MODEL}
             Manufacturer: ${Build.MANUFACTURER}
             Hardware: ${Build.HARDWARE}
             Board: ${Build.BOARD}
            Android:
             Android: ${Build.VERSION.RELEASE}
             SDK: ${Build.VERSION.SDK_INT}
            AI APIs:
             NNAPI: ${if (hasNnapi) "AVAILABLE" else "UNAVAILABLE"}
             Vulkan: ${if (hasVulkan) "AVAILABLE" else "UNAVAILABLE"}
             OpenCL: ${if (hasOpenCL) "AVAILABLE" else "UNAVAILABLE"}
            Qualcomm
             Qualcomm platform: ${if (platform.isNotEmpty()) platform else "UNKNOWN"}
             QNN Lib: ${if (hasQnn) "DETECTED" else "NOT DETECTED"}
             SNPE: ${if (hasSnpe) "DETECTED" else "NOT DETECTED"}
             ADSP/HTP infrastructure: ${if (hasDsp) "DETECTED" else "NOT DETECTED"}
            STATUS
             AI infrastructure: ${if (hasQnn || hasSnpe || hasDsp || hasNnapi) "DETECTED" else "NOT DETECTED"}
        """.trimIndent()

        val initialStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isNativeLoaded) {
            "RUNNING"
        } else {
            "NOT TESTED"
        }

        val initialNnapiText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (isNativeLoaded) {
                "  Enumerating devices and running inference pipeline..."
            } else {
                "  Native enumeration not available in this build\n  (Library libnnapi_devices.so not found)"
            }
        } else {
            "  NNAPI Device Enumeration requires Android 10+ (API 29)"
        }

        text.text = """
            $header
             NNAPI inference: $initialStatus

            NNAPI ACCELERATORS:
            $initialNnapiText
        """.trimIndent()

        text.textSize = 18f
        text.setPadding(32, 32, 32, 32)
        setContentView(scrollView)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isNativeLoaded) {
            Thread {
                val reportText = try {
                    val devices = getNnapiDevices()
                    if (devices.isNotEmpty()) {
                        devices.map { dev ->
                            val inferenceReport = runNnapiInference(dev.nnapiIndex)
                            " • ${dev.name}\n" +
                            "   Type: ${dev.getTypeName()}\n" +
                            "   Version: ${dev.version}\n" +
                            "   Feature Level: ${dev.featureLevel}\n" +
                            "   $inferenceReport"
                        }.joinToString(separator = "\n\n")
                    } else {
                        "  No NNAPI devices reported"
                    }
                } catch (e: Exception) {
                    "Error running NNAPI inference: ${e.message}"
                }

                runOnUiThread {
                    val inferenceStatus = if (reportText == "  No NNAPI devices reported") {
                        "NOT TESTED"
                    } else {
                        "ATTEMPTED (see per-device results)"
                    }
                    text.text = """
                        $header
                         NNAPI inference: $inferenceStatus

                        NNAPI ACCELERATORS:
                        $reportText
                    """.trimIndent()
                }
            }.start()
        }
    }

    private fun getSystemProperty(name: String): String {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("getprop", name))
            process.inputStream.bufferedReader().use { it.readText().trim() }
        } catch (e: Exception) { "" }
    }
}
