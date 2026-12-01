package com.npux.app

import android.app.Activity
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.collect
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

class LocalLlmActivity : Activity() {

    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var statusView: TextView
    private lateinit var modelView: TextView
    private lateinit var backendSpinner: Spinner
    private lateinit var promptInput: EditText
    private lateinit var responseView: TextView
    private lateinit var initializeButton: Button
    private lateinit var sendButton: Button

    @Volatile private var selectedModel: File? = null
    @Volatile private var engine: Engine? = null
    @Volatile private var conversation: com.google.ai.edge.litertlm.Conversation? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }

        page.addView(TextView(this).apply {
            text = "NPU-X 0.3.0 — LiteRT-LM"
            textSize = 22f
        })
        page.addView(TextView(this).apply {
            text = "Teste LLM local em CPU ou GPU. Esta tela ainda não oferece execução em NPU. O modelo não vem no APK; selecione um arquivo .litertlm compatível."
            textSize = 15f
            setPadding(0, dp(8), 0, dp(12))
        })

        val chooseModelButton = Button(this).apply {
            text = "Selecionar modelo .litertlm"
            setOnClickListener { openModelPicker() }
        }
        page.addView(chooseModelButton)

        modelView = TextView(this).apply {
            text = "Nenhum modelo selecionado"
            setPadding(0, dp(4), 0, dp(8))
        }
        page.addView(modelView)

        backendSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@LocalLlmActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("GPU (Adreno)", "CPU")
            )
        }
        page.addView(backendSpinner)

        initializeButton = Button(this).apply {
            text = "Inicializar runtime"
            setOnClickListener { initializeRuntime() }
        }
        page.addView(initializeButton)

        statusView = TextView(this).apply {
            text = "Aguardando modelo"
            textSize = 14f
            setPadding(0, dp(4), 0, dp(8))
        }
        page.addView(statusView)

        promptInput = EditText(this).apply {
            hint = "Digite uma mensagem para o modelo"
            minLines = 2
            maxLines = 4
            setSingleLine(false)
        }
        page.addView(promptInput)

        sendButton = Button(this).apply {
            text = "Enviar"
            isEnabled = false
            setOnClickListener { sendPrompt() }
        }
        page.addView(sendButton)

        responseView = TextView(this).apply {
            textSize = 16f
            setTextIsSelectable(true)
            setPadding(0, dp(8), 0, dp(16))
        }
        page.addView(responseView)

        val scroll = ScrollView(this).apply {
            addView(page)
        }
        setContentView(scroll)
    }

    private fun openModelPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, PICK_MODEL_REQUEST)
    }

    @Deprecated("Uses the platform document picker to avoid adding an Activity dependency")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK_MODEL_REQUEST || resultCode != RESULT_OK) return
        val uri = data?.data ?: return

        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: SecurityException) {
            // Some document providers grant access only for the current operation.
        }

        statusView.text = "Copiando modelo para o armazenamento privado do app..."
        initializeButton.isEnabled = false
        worker.execute {
            try {
                val displayName = getDisplayName(uri)
                require(displayName.endsWith(".litertlm", ignoreCase = true)) {
                    "Selecione um arquivo com extensão .litertlm"
                }
                val copiedFile = copyModelToAppStorage(uri, displayName)
                selectedModel = copiedFile
                runOnUiThread {
                    modelView.text = "Modelo: ${copiedFile.name} (${formatBytes(copiedFile.length())})"
                    statusView.text = "Modelo pronto para inicialização"
                    initializeButton.isEnabled = true
                }
            } catch (error: Exception) {
                runOnUiThread {
                    statusView.text = "Falha ao carregar modelo: ${error.message}"
                    initializeButton.isEnabled = true
                }
            }
        }
    }

    private fun initializeRuntime() {
        val model = selectedModel
        if (model == null || !model.isFile) {
            statusView.text = "Selecione um arquivo .litertlm primeiro"
            return
        }

        initializeButton.isEnabled = false
        sendButton.isEnabled = false
        statusView.text = "Inicializando LiteRT-LM em segundo plano..."
        val useGpu = backendSpinner.selectedItemPosition == 0

        worker.execute {
            try {
                conversation?.close()
                engine?.close()

                val selectedBackend = if (useGpu) Backend.GPU() else Backend.CPU()
                val newEngine = Engine(
                    EngineConfig(
                        modelPath = model.absolutePath,
                        backend = selectedBackend,
                        cacheDir = cacheDir.absolutePath
                    )
                )
                newEngine.initialize()
                val newConversation = newEngine.createConversation()
                engine = newEngine
                conversation = newConversation

                runOnUiThread {
                    statusView.text = "Runtime pronto — backend solicitado: ${if (useGpu) "GPU" else "CPU"}"
                    initializeButton.isEnabled = true
                    sendButton.isEnabled = true
                }
            } catch (error: Exception) {
                runOnUiThread {
                    statusView.text = "Falha ao inicializar LiteRT-LM: ${error.message}"
                    initializeButton.isEnabled = true
                    sendButton.isEnabled = false
                }
            }
        }
    }

    private fun sendPrompt() {
        val prompt = promptInput.text.toString().trim()
        val activeConversation = conversation
        if (activeConversation == null) {
            statusView.text = "Inicialize um modelo antes de enviar mensagens"
            return
        }
        if (prompt.isEmpty()) return

        promptInput.text.clear()
        responseView.append("\nVocê: $prompt\nNPU-X: ")
        statusView.text = "Gerando resposta..."
        sendButton.isEnabled = false

        worker.execute {
            try {
                runBlocking {
                    activeConversation.sendMessageAsync(prompt).collect { message ->
                        val text = message.toString()
                        if (text.isNotEmpty()) {
                            runOnUiThread { responseView.append(text) }
                        }
                    }
                }
                runOnUiThread {
                    responseView.append("\n")
                    statusView.text = "Geração concluída"
                    sendButton.isEnabled = true
                }
            } catch (error: Exception) {
                runOnUiThread {
                    responseView.append("\n[Erro: ${error.message}]\n")
                    statusView.text = "Falha durante a geração"
                    sendButton.isEnabled = true
                }
            }
        }
    }

    private fun getDisplayName(uri: Uri): String {
        val cursor: Cursor? = contentResolver.query(uri, null, null, null, null)
        cursor?.use {
            val column = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (column >= 0 && it.moveToFirst()) return it.getString(column)
        }
        return uri.lastPathSegment ?: "model.litertlm"
    }

    private fun copyModelToAppStorage(uri: Uri, displayName: String): File {
        val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val target = File(filesDir, safeName)
        val temporary = File(filesDir, "$safeName.part")
        contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "Não foi possível abrir o arquivo selecionado" }
            FileOutputStream(temporary).use { output -> input.copyTo(output) }
        }
        if (!temporary.renameTo(target)) {
            temporary.delete()
            error("Não foi possível salvar o modelo no armazenamento do app")
        }
        return target
    }

    private fun formatBytes(bytes: Long): String {
        val megabytes = bytes / (1024.0 * 1024.0)
        return "%.1f MB".format(megabytes)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        val activeConversation = conversation
        val activeEngine = engine
        worker.execute {
            runCatching { activeConversation?.close() }
            runCatching { activeEngine?.close() }
        }
        worker.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val PICK_MODEL_REQUEST = 301
    }
}
