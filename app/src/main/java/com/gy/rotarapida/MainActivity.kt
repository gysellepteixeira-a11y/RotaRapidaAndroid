package com.gy.rotarapida

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import com.google.android.material.textfield.TextInputEditText

class MainActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var diagnostics: TextView

    private val refreshStatus = object : Runnable {
        override fun run() {
            status.text = Prefs.status(this@MainActivity)
            diagnostics.text = getSharedPreferences("rota_rapida", MODE_PRIVATE).all
                .filterKeys { it.startsWith("diagnostic.") }
                .entries.sortedByDescending { it.key.substringAfterLast('.').toLongOrNull() ?: 0L }
                .take(5).joinToString("\n\n") { it.value?.toString().orEmpty() }
                .ifBlank { "Sem execuções registradas." }
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val group = findViewById<TextInputEditText>(R.id.editGroupName)
        val save = findViewById<Button>(R.id.buttonSave)
        val enabled = findViewById<SwitchCompat>(R.id.switchEnabled)
        val accessibility = findViewById<Button>(R.id.buttonAccessibility)
        status = findViewById(R.id.textStatus)
        diagnostics = findViewById(R.id.textDiagnostics)
        val experimental = findViewById<SwitchCompat>(R.id.switchV8525Experimental)

        group.setText(Prefs.groupName(this))
        enabled.isChecked = Prefs.isEnabled(this)
        experimental.isChecked = Prefs.isV8525ExperimentalEnabled(this)

        save.setOnClickListener {
            Prefs.setGroupName(this, group.text?.toString().orEmpty())
            Prefs.setStatus(
                this,
                if (Prefs.groupName(this).isBlank())
                    "Digite o nome exato do grupo antes de ativar."
                else
                    "Grupo salvo: ${Prefs.groupName(this)}"
            )
        }

        enabled.setOnCheckedChangeListener { _, checked ->
            Prefs.setEnabled(this, checked)
            Prefs.setStatus(
                this,
                when {
                    checked && Prefs.groupName(this).isBlank() ->
                        "Automação ligada, mas falta configurar o nome do grupo."
                    checked ->
                        "Automação ligada. Abra o grupo no WhatsApp."
                    else ->
                        "Automação desligada."
                }
            )
        }

        experimental.setOnCheckedChangeListener { _, checked ->
            val groupName = Prefs.groupName(this)
            Prefs.setV8525ExperimentalEnabled(this, checked && groupName.isNotBlank())
            Prefs.setStatus(this, when {
                checked && groupName.isBlank() ->
                    "V85.25 não ativada: configure primeiro o nome exato do grupo de teste."
                checked -> "V85.25 experimental ativa somente em: $groupName"
                else -> "OCR experimental desligado; permanece o reconhecedor original."
            })
            if (checked && groupName.isBlank()) experimental.isChecked = false
        }

        accessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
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
