package com.npux.app

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

data class NnapiDevice(val name: String, val type: Int, val version: String, val featureLevel: Int, val nnapiIndex: Int) {
    fun getTypeName(): String = when (type) {
        1 -> "Desconhecido"
        2 -> "CPU"
        3 -> "GPU"
        4 -> "Acelerador (NPU/DSP)"
        else -> "Outro ($type)"
    }
}

class MainActivity : Activity() {
    private external fun getNnapiDevices(): Array<NnapiDevice>
    private external fun runNnapiInference(deviceIndex: Int): String
    private lateinit var conversationView: TextView
    private lateinit var deviceSummaryView: TextView
    private lateinit var runDiagnosticButton: Button

    companion object {
        private var isNativeLoaded = false
        init {
            isNativeLoaded = try { System.loadLibrary("nnapi_devices"); true } catch (_: UnsatisfiedLinkError) { false }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(createAssistantScreen())
        showWelcome()
        refreshDeviceSummary()
    }

    private fun createAssistantScreen(): View {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            setBackgroundColor(Color.rgb(12, 18, 32))
        }
        page.addView(TextView(this).apply {
            text = "NPU-X"
            textSize = 28f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
        })
        page.addView(TextView(this).apply {
            text = "Assistente de IA local · v0.3.1"
            textSize = 15f
            setTextColor(Color.rgb(165, 180, 210))
            setPadding(0, dp(2), 0, dp(16))
        })
        page.addView(card("Status do dispositivo", "Verificando capacidade de IA local…").also { deviceSummaryView = it })
        page.addView(sectionTitle("Ferramentas"))
        page.addView(actionButton("Executar modelo local", "Abra LiteRT-LM em CPU ou GPU") {
            startActivity(Intent(this, LocalLlmActivity::class.java))
        })
        runDiagnosticButton = actionButton("Diagnóstico NNAPI", "Enumere aceleradores e valide uma inferência") { runNnapiDiagnostic() }
        page.addView(runDiagnosticButton)
        page.addView(actionButton("Atualizar informações", "Releia o estado do aparelho e das bibliotecas") {
            refreshDeviceSummary()
            appendAssistant("Informações do dispositivo atualizadas.")
        })
        page.addView(sectionTitle("Conversa"))
        conversationView = TextView(this).apply {
            textSize = 16f
            setTextColor(Color.rgb(230, 235, 245))
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = rounded(Color.rgb(25, 36, 58), 16)
            setTextIsSelectable(true)
        }
        page.addView(conversationView, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        val inputRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val input = EditText(this).apply {
            hint = "Pergunte ou peça uma ferramenta"
            setHintTextColor(Color.rgb(150, 165, 190))
            setTextColor(Color.WHITE)
            setSingleLine(true)
            background = rounded(Color.rgb(25, 36, 58), 16)
            setPadding(dp(14), dp(4), dp(14), dp(4))
        }
        inputRow.addView(input, LinearLayout.LayoutParams(0, dp(52), 1f).apply { rightMargin = dp(8) })
        inputRow.addView(Button(this).apply {
            text = "Enviar"
            setOnClickListener {
                val request = input.text.toString().trim()
                if (request.isNotEmpty()) { input.text.clear(); handleAssistantRequest(request) }
            }
        }, LinearLayout.LayoutParams(-2, dp(52)))
        page.addView(inputRow)
        return ScrollView(this).apply { addView(page) }
    }

    private fun showWelcome() {
        conversationView.text = "NPU-X está pronto. Posso abrir a execução do modelo, atualizar o diagnóstico ou rodar o teste NNAPI.\n\nA execução LiteRT-LM disponível nesta versão usa CPU ou GPU; NPU permanece em investigação separada."
    }

    private fun handleAssistantRequest(request: String) {
        appendAssistant("Você: $request")
        val normalized = request.lowercase()
        when {
            normalized.contains("modelo") || normalized.contains("execut") || normalized.contains("llm") -> {
                appendAssistant("Abrindo a execução do modelo local.")
                startActivity(Intent(this, LocalLlmActivity::class.java))
            }
            normalized.contains("nnapi") || normalized.contains("diagn") || normalized.contains("npu") -> {
                appendAssistant("Iniciando o diagnóstico NNAPI.")
                runNnapiDiagnostic()
            }
            normalized.contains("status") || normalized.contains("dispositivo") || normalized.contains("hardware") -> {
                refreshDeviceSummary(); appendAssistant("Atualizei o status do dispositivo acima.")
            }
            else -> appendAssistant("Ainda não há um modelo inicializado nesta tela. Use “Executar modelo local” para conversar com um modelo .litertlm, ou peça diagnóstico, status ou NNAPI.")
        }
    }

    private fun refreshDeviceSummary() {
        val nnapi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1
        val vulkan = packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION)
        val openCl = arrayOf("/system/vendor/lib64/libOpenCL.so", "/vendor/lib64/libOpenCL.so", "/system/lib64/libOpenCL.so").any { File(it).exists() }
        val platform = getSystemProperty("ro.board.platform").ifBlank { "não informado" }
        deviceSummaryView.text = "Status do dispositivo\n${Build.MODEL} · Android ${Build.VERSION.RELEASE}\nPlataforma: $platform\nNNAPI: ${availability(nnapi)}  ·  Vulkan: ${availability(vulkan)}  ·  OpenCL: ${availability(openCl)}"
    }

    private fun runNnapiDiagnostic() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !isNativeLoaded) {
            appendAssistant("O diagnóstico NNAPI requer Android 10+ e a biblioteca nativa desta compilação.")
            return
        }
        runDiagnosticButton.isEnabled = false
        appendAssistant("Diagnóstico NNAPI em execução…")
        Thread {
            val report = try {
                val devices = getNnapiDevices()
                if (devices.isEmpty()) "Nenhum acelerador NNAPI foi informado." else devices.joinToString("\n\n") { device ->
                    "${device.name} (${device.getTypeName()})\n${runNnapiInference(device.nnapiIndex)}"
                }
            } catch (error: Exception) { "Falha no diagnóstico: ${error.message}" }
            runOnUiThread { appendAssistant("Resultado NNAPI:\n$report"); runDiagnosticButton.isEnabled = true }
        }.start()
    }

    private fun appendAssistant(message: String) { conversationView.append("\n\n$message") }
    private fun card(title: String, content: String) = TextView(this).apply {
        text = "$title\n$content"; textSize = 15f; setTextColor(Color.rgb(230, 235, 245)); setPadding(dp(16), dp(14), dp(16), dp(14)); background = rounded(Color.rgb(25, 36, 58), 16)
    }.also { it.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) } }
    private fun sectionTitle(text: String) = TextView(this).apply { this.text = text; textSize = 18f; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD); setPadding(0, dp(8), 0, dp(6)) }
    private fun actionButton(title: String, detail: String, onClick: () -> Unit) = Button(this).apply { text = "$title\n$detail"; isAllCaps = false; gravity = Gravity.START or Gravity.CENTER_VERTICAL; setOnClickListener { onClick() } }.also { it.layoutParams = LinearLayout.LayoutParams(-1, dp(68)).apply { bottomMargin = dp(8) } }
    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radiusDp).toFloat() }
    private fun availability(value: Boolean) = if (value) "disponível" else "indisponível"
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun getSystemProperty(name: String): String = try { Runtime.getRuntime().exec(arrayOf("getprop", name)).inputStream.bufferedReader().use { it.readText().trim() } } catch (_: Exception) { "" }
}
