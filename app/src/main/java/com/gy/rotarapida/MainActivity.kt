package com.gy.rotarapida

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.ViewGroup
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import com.google.android.material.textfield.TextInputEditText

class MainActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var neighborhoodList: LinearLayout
    private val neighborhoodNames = mutableListOf<String>()

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun captureNeighborhoodRows() {
        neighborhoodNames.clear()
        for (i in 0 until neighborhoodList.childCount) {
            val row = neighborhoodList.getChildAt(i) as? LinearLayout ?: continue
            val edit = row.findViewWithTag<EditText>("name") ?: continue
            neighborhoodNames += edit.text?.toString().orEmpty()
        }
    }

    private fun renderNeighborhoodRows() {
        neighborhoodList.removeAllViews()

        neighborhoodNames.forEachIndexed { index, value ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) }
            }

            val number = TextView(this).apply {
                text = "${index + 1}."
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(30), dp(48))
            }

            val edit = EditText(this).apply {
                tag = "name"
                setText(value)
                isSingleLine = true
                textSize = 14f
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f
                )
            }

            fun smallButton(label: String) = Button(this).apply {
                text = label
                textSize = 14f
                minWidth = 0
                minimumWidth = 0
                setPadding(0, 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(dp(42), dp(44)).apply {
                    marginStart = dp(3)
                }
            }

            val up = smallButton("↑")
            val down = smallButton("↓")
            val remove = smallButton("×")

            up.isEnabled = index > 0
            down.isEnabled = index < neighborhoodNames.lastIndex

            up.setOnClickListener {
                captureNeighborhoodRows()
                if (index > 0) {
                    val temp = neighborhoodNames[index - 1]
                    neighborhoodNames[index - 1] = neighborhoodNames[index]
                    neighborhoodNames[index] = temp
                    renderNeighborhoodRows()
                }
            }

            down.setOnClickListener {
                captureNeighborhoodRows()
                if (index < neighborhoodNames.lastIndex) {
                    val temp = neighborhoodNames[index + 1]
                    neighborhoodNames[index + 1] = neighborhoodNames[index]
                    neighborhoodNames[index] = temp
                    renderNeighborhoodRows()
                }
            }

            remove.setOnClickListener {
                captureNeighborhoodRows()
                if (index in neighborhoodNames.indices) {
                    neighborhoodNames.removeAt(index)
                    renderNeighborhoodRows()
                }
            }

            row.addView(number)
            row.addView(edit)
            row.addView(up)
            row.addView(down)
            row.addView(remove)
            neighborhoodList.addView(row)
        }
    }

    private fun loadNeighborhoodEditor() {
        neighborhoodNames.clear()
        neighborhoodNames.addAll(Prefs.neighborhoods(this))
        renderNeighborhoodRows()
    }

    private fun saveNeighborhoodEditor() {
        captureNeighborhoodRows()

        val cleaned = neighborhoodNames
            .map { it.trim() }
            .filter { it.isNotBlank() }

        if (cleaned.isEmpty()) {
            Prefs.setStatus(this, "Adicione pelo menos um bairro antes de salvar.")
            return
        }

        val seen = mutableSetOf<String>()
        val unique = mutableListOf<String>()
        for (name in cleaned) {
            val key = RouteParser.normalize(name)
            if (key.isNotBlank() && seen.add(key)) unique += name
        }

        Prefs.setNeighborhoods(this, unique)
        RouteParser.configurePriorities(unique)
        neighborhoodNames.clear()
        neighborhoodNames.addAll(unique)
        renderNeighborhoodRows()
        Prefs.setStatus(
            this,
            "Bairros salvos: ${unique.size}. A ordem atual define a prioridade."
        )
    }
    private lateinit var speedDiagnostic: TextView
    private lateinit var lastMessage: TextView

    private val refreshStatus = object : Runnable {
        override fun run() {
            status.text = Prefs.status(this@MainActivity)
            speedDiagnostic.text = Prefs.speedDiagnostic(this@MainActivity)
            lastMessage.text = Prefs.lastMessage(this@MainActivity)
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        val includeFake = findViewById<androidx.appcompat.widget.SwitchCompat>(
            R.id.switchIncludeFake
        )
        includeFake.isChecked = Prefs.includeFake(this)
        includeFake.setOnCheckedChangeListener { _, checked ->
            Prefs.setIncludeFake(this, checked)
        }


        requestImagePermissionIfNeeded()
        requestNotificationPermissionIfNeeded()

        val group = findViewById<TextInputEditText>(R.id.editGroupName)
        val save = findViewById<Button>(R.id.buttonSave)
        val enabled = findViewById<SwitchCompat>(R.id.switchEnabled)
        val floatingOverlay = findViewById<SwitchCompat>(R.id.switchFloatingOverlay)
        val accessibility = findViewById<Button>(R.id.buttonAccessibility)
        val searchAgain = findViewById<Button>(R.id.buttonSearchAgain)
        val addNeighborhood = findViewById<Button>(R.id.buttonAddNeighborhood)
        val saveNeighborhoods = findViewById<Button>(R.id.buttonSaveNeighborhoods)
        val restoreNeighborhoods = findViewById<Button>(R.id.buttonRestoreNeighborhoods)
        val messageName = findViewById<TextInputEditText>(R.id.editMessageName)
        val messageId = findViewById<TextInputEditText>(R.id.editMessageId)
        val messageModal = findViewById<TextInputEditText>(R.id.editMessageModal)
        val saveMessage = findViewById<Button>(R.id.buttonSaveMessage)
        val messagePreview = findViewById<TextView>(R.id.textMessagePreview)
        neighborhoodList = findViewById(R.id.neighborhoodList)
        status = findViewById(R.id.textStatus)
        speedDiagnostic = findViewById(R.id.textSpeedDiagnostic)
        val copyDiagnostic = findViewById<Button>(R.id.buttonCopyDiagnostic)
        lastMessage = findViewById(R.id.textLastMessage)

        group.setText(Prefs.groupName(this))
        enabled.isChecked = Prefs.isEnabled(this)
        loadNeighborhoodEditor()
        floatingOverlay.isChecked = Prefs.floatingOverlayEnabled(this)
        messageName.setText(Prefs.messageName(this))
        messageId.setText(Prefs.messageId(this))
        messageModal.setText(Prefs.messageModal(this))

        fun updateMessagePreview() {
            messagePreview.text =
                "Nome: ${messageName.text?.toString().orEmpty()}\n" +
                    "ID: ${messageId.text?.toString().orEmpty()}\n" +
                    "Modal: ${messageModal.text?.toString().orEmpty()}\n" +
                    "Gaiola: [automática]"
        }

        val messageWatcher = object : TextWatcher {
            override fun beforeTextChanged(
                s: CharSequence?,
                start: Int,
                count: Int,
                after: Int
            ) = Unit

            override fun onTextChanged(
                s: CharSequence?,
                start: Int,
                before: Int,
                count: Int
            ) = updateMessagePreview()

            override fun afterTextChanged(s: Editable?) = Unit
        }

        messageName.addTextChangedListener(messageWatcher)
        messageId.addTextChangedListener(messageWatcher)
        messageModal.addTextChangedListener(messageWatcher)
        updateMessagePreview()

        save.setOnClickListener {
            Prefs.setGroupName(this, group.text?.toString().orEmpty())
            if (Prefs.groupName(this).isBlank() && Prefs.isEnabled(this)) {
                Prefs.setEnabled(this, false)
                enabled.isChecked = false
            }
            Prefs.setStatus(
                this,
                if (Prefs.groupName(this).isBlank())
                    "Digite o nome exato do grupo antes de ativar."
                else
                    "Grupo salvo: ${Prefs.groupName(this)}"
            )
        }

        enabled.setOnCheckedChangeListener { _, checked ->
            if (checked && Prefs.groupName(this).isBlank()) {
                Prefs.setEnabled(this, false)
                Prefs.setStatus(
                    this,
                    "BLOQUEADO: configure e salve o nome exato do grupo de testes antes de ativar."
                )
                enabled.isChecked = false
                status.text = Prefs.status(this)
                return@setOnCheckedChangeListener
            }
            Prefs.setEnabled(this, checked)
            Prefs.setStatus(
                this,
                if (checked) "Automação ligada somente no grupo configurado."
                else "Automação desligada."
            )
        }


        floatingOverlay.setOnCheckedChangeListener { _, checked ->
            Prefs.setFloatingOverlayEnabled(this, checked)
            Prefs.setStatus(
                this,
                if (checked)
                    "Botão flutuante ativado."
                else
                    "Botão flutuante ocultado."
            )
        }

        addNeighborhood.setOnClickListener {
            captureNeighborhoodRows()
            neighborhoodNames += ""
            renderNeighborhoodRows()
            neighborhoodList.getChildAt(neighborhoodList.childCount - 1)
                ?.findViewWithTag<EditText>("name")
                ?.requestFocus()
        }

        saveNeighborhoods.setOnClickListener {
            saveNeighborhoodEditor()
        }

        restoreNeighborhoods.setOnClickListener {
            neighborhoodNames.clear()
            neighborhoodNames.addAll(Prefs.defaultNeighborhoods())
            renderNeighborhoodRows()
            Prefs.setNeighborhoods(this, neighborhoodNames)
            RouteParser.configurePriorities(neighborhoodNames)
            Prefs.setStatus(this, "Bairros padrão restaurados.")
        }

        saveMessage.setOnClickListener {
            val name = messageName.text?.toString().orEmpty().trim()
            val id = messageId.text?.toString().orEmpty().trim()
            val modal = messageModal.text?.toString().orEmpty().trim()

            if (name.isBlank() || id.isBlank() || modal.isBlank()) {
                Prefs.setStatus(
                    this,
                    "Preencha Nome, ID e Modal antes de salvar a mensagem."
                )
            } else {
                Prefs.setMessageProfile(this, name, id, modal)
                updateMessagePreview()
                Prefs.setStatus(this, "Mensagem salva.")
            }
        }

        accessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }


        copyDiagnostic.setOnClickListener {
            val text = Prefs.speedDiagnostic(this)
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(
                ClipData.newPlainText("Diagnostico Rota Rapida", text)
            )
            Toast.makeText(this, "Diagnóstico copiado", Toast.LENGTH_SHORT).show()
        }


        searchAgain.setOnClickListener {
            Prefs.setSearchArmed(this, true)
            Prefs.setNeedsPrime(this, false)
            Prefs.setStatus(
                this,
                "Procurar novamente ativado. Aguardando rota no grupo configurado."
            )
        }
    }

    private fun requestImagePermissionIfNeeded() {
        val permission = if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(permission), 714)
            Prefs.setStatus(
                this,
                "Permita acesso a TODAS as fotos para ler a imagem original do WhatsApp."
            )
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                715
            )
        }
    }

    override fun onResume() {
        super.onResume()
        handler.post(refreshStatus)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refreshStatus)
    }
}
