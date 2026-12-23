package app.toque.ui.screens

import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.toque.ai.AiClient
import app.toque.ai.AiKeyReceiver
import app.toque.ai.AiSettings
import app.toque.core.ai.AiKeyOffer
import app.toque.core.ai.AiProvider
import app.toque.core.ai.AiProviders
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.core.qr.QrCode
import app.toque.ui.Icon
import app.toque.ui.MainActivity
import app.toque.ui.QrView
import app.toque.ui.Screen
import app.toque.ui.Ui

/**
 * La clé API d'un fournisseur. Une clé fait plus de cent caractères : le chemin court est de la coller
 * sur son téléphone (QR code à gauche, voir [AiKeyReceiver]) ; la saisie sur le robot reste possible.
 * La clé n'est jamais réaffichée une fois enregistrée ; l'écran ne se capture pas (le QR code porte un secret).
 */
internal class AiKeyScreen(a: MainActivity, private val provider: AiProvider = AiProviders.OPENAI) : Screen(a) {
    override val title = tr("Clé API %s", provider.label)
    private enum class Code { STARTING, SHOWN, RECEIVED, EXPIRED, NO_WIFI }

    private lateinit var qr: QrView
    private lateinit var qrMessage: TextView
    private lateinit var validTime: TextView
    private lateinit var newCode: View
    private lateinit var state: TextView
    private lateinit var checkLine: TextView
    private lateinit var cloudButton: View
    private lateinit var verifyButton: View
    private lateinit var eraseButton: View
    private lateinit var input: EditText
    private lateinit var counter: TextView
    private lateinit var showButton: View
    private lateinit var save: LinearLayout
    private lateinit var scroll: ScrollView
    private var receiver: AiKeyReceiver? = null
    private var code = Code.STARTING
    private var until = 0L
    private var checking: AiClient.Task? = null
    private var checkText = ""
    private var checkColor = Ui.TEXT2
    private var secureBefore = false
    private var working = false
    private var visible = false
    private var active = false
    private val tick = object : Runnable {
        override fun run() {
            if (!active) return
            if (code == Code.SHOWN && (SystemClock.elapsedRealtime() >= until || receiver?.open == false)) expire()
            renderCode()
            view.postDelayed(this, 1000)
        }
    }

    override fun build(): View {
        val root = Ui.horizontal(c, Gravity.TOP)
        root.setPadding(Ui.u(24), Ui.u(6), Ui.u(24), Ui.u(18))

        // ---- à gauche : depuis le téléphone
        val left = Ui.vertical(c, Gravity.CENTER_HORIZONTAL)
        left.background = Ui.round(Ui.SURFACE, 24f)
        left.setPadding(Ui.u(20), Ui.u(8), Ui.u(20), Ui.u(14))
        left.addView(label(tr("Depuis le téléphone")), Ui.lp(Ui.MATCH, Ui.WRAP))
        val qrBox = FrameLayout(c)
        qr = QrView(c)
        qrBox.addView(qr, Ui.flp())
        qrMessage = Ui.text(c, "", 18f, Ui.TEXT2).apply {
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.15f)
            setPadding(Ui.u(16), 0, Ui.u(16), 0)
        }
        qrBox.addView(qrMessage, Ui.flp(Ui.MATCH, Ui.WRAP, Gravity.CENTER))
        left.addView(qrBox, LinearLayout.LayoutParams(Ui.u(QR_SIZE), Ui.u(QR_SIZE)).apply { topMargin = Ui.u(10) })
        left.addView(Ui.text(c, tr("1. Téléphone sur le même Wi-Fi.\n2. Scannez le code avec l'appareil photo.\n3. Collez la clé et envoyez-la."),
            16f, Ui.TEXT).apply { setLineSpacing(0f, 1.2f) }, Ui.lp(Ui.MATCH, Ui.WRAP, t = 10))
        left.addView(View(c), LinearLayout.LayoutParams(1, 0, 1f))
        val bottom = Ui.horizontal(c)
        validTime = Ui.text(c, "", 15f, Ui.TEXT2)
        bottom.addView(validTime, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        newCode = Ui.button(c, tr("Nouveau code"), Ui.Style.GHOST, height = 46, textSize = 16f) { openCode() }
        bottom.addView(newCode, Ui.lp(Ui.WRAP, Ui.WRAP, l = 12))
        left.addView(bottom, Ui.lp(Ui.MATCH, Ui.WRAP))
        root.addView(left, LinearLayout.LayoutParams(Ui.u(380), Ui.MATCH).apply { rightMargin = Ui.u(24) })

        // ---- à droite : où en est la clé, et la saisie sur le robot
        val right = Ui.vertical(c)
        val status = card()
        status.addView(label(provider.label))
        state = Ui.text(c, "", 22f, Ui.TEXT, Ui.MEDIUM)
        status.addView(state, Ui.lp(t = 8))
        checkLine = Ui.text(c, "", 17f, Ui.TEXT2).apply { setLineSpacing(0f, 1.15f) }
        status.addView(checkLine, Ui.lp(t = 6))
        val actions = Ui.horizontal(c)
        verifyButton = Ui.button(c, tr("Vérifier la clé"), Ui.Style.SECONDARY, Icon.Kind.CHECK, height = 52, textSize = 17f) { verify() }
        actions.addView(verifyButton, Ui.lp(Ui.WRAP, Ui.WRAP, r = 10))
        cloudButton = Ui.button(c, tr("Activer le traitement cloud"), Ui.Style.PRIMARY, height = 52, textSize = 17f) {
            AiSettings(c).cloud = true
            refresh()
            verify()
        }
        actions.addView(cloudButton, Ui.lp(Ui.WRAP, Ui.WRAP, r = 10))
        eraseButton = Ui.button(c, tr("Effacer la clé API"), Ui.Style.GHOST, Icon.Kind.TRASH, height = 52, textSize = 17f) { erase() }
        actions.addView(eraseButton)
        status.addView(actions, Ui.lp(t = 12))
        right.addView(status, Ui.lp(Ui.MATCH, Ui.WRAP))

        val typing = card()
        typing.addView(label(tr("Ou la saisir sur le robot")))
        input = EditText(c).apply {
            hint = tr("Clé API %s", provider.label)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Ui.uf(20f))
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.TEXT3)
            setSingleLine()
            background = Ui.round(Ui.SURFACE2, 16f, Ui.STROKE, 1f)
            setPadding(Ui.u(16), Ui.u(10), Ui.u(16), Ui.u(10))
            inputType = TYPE_HIDDEN
            typeface = Ui.REGULAR
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_DONE or 0x01000000
            isSaveEnabled = false
            setOnEditorActionListener { _, _, _ -> store(); true }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) { renderCounter() }
            })
        }
        typing.addView(input, Ui.lp(t = 10))
        val row = Ui.horizontal(c, Gravity.CENTER_VERTICAL)
        save = Ui.button(c, tr("Enregistrer"), Ui.Style.PRIMARY, Icon.Kind.CHECK, height = 52, textSize = 17f) { store() }
        row.addView(save, Ui.lp(Ui.WRAP, Ui.WRAP, r = 10))
        showButton = Ui.button(c, tr("Afficher la clé"), Ui.Style.GHOST, height = 52, textSize = 17f) {
            visible = !visible
            val at = input.selectionEnd
            input.inputType = if (visible) TYPE_SHOWN else TYPE_HIDDEN
            input.typeface = Ui.REGULAR
            input.setSelection(at.coerceIn(0, input.text.length))
        }
        row.addView(showButton, Ui.lp(Ui.WRAP, Ui.WRAP, r = 10))
        counter = Ui.text(c, "", 16f, Ui.TEXT2)
        row.addView(counter)
        typing.addView(row, Ui.lp(t = 12))
        right.addView(typing, Ui.lp(Ui.MATCH, Ui.WRAP, t = 14))
        right.addView(Ui.text(c, tr("La clé est chiffrée sur ce robot et n'est envoyée qu'à %s.", provider.label), 15f, Ui.TEXT2)
            .apply { setLineSpacing(0f, 1.15f) }, Ui.lp(t = 10, l = 6))
        scroll = Ui.scroll(c, right)
        root.addView(scroll, LinearLayout.LayoutParams(0, Ui.MATCH, 1f))
        return root
    }

    private fun card(): LinearLayout = Ui.vertical(c).apply {
        background = Ui.round(Ui.SURFACE, 24f)
        setPadding(Ui.u(20), Ui.u(8), Ui.u(20), Ui.u(16))
    }

    private fun label(t: String): TextView =
        Ui.text(c, t.uppercase(I18n.locale), 15f, Ui.TEXT2, Ui.MEDIUM).apply { letterSpacing = 0.08f; setPadding(0, Ui.u(10), 0, 0) }

    override fun onShow() {
        active = true
        secureBefore = a.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
        a.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        refresh()
        renderCounter()
        openCode()
        view.removeCallbacks(tick)
        view.postDelayed(tick, 1000)
    }

    override fun onHide() {
        active = false
        closeCode()
        checking?.cancel()
        checking = null
        input.text.clear()
        if (!secureBefore) a.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    /** Appli en arrière-plan : le champ se vide et le code ne vaut plus rien. */
    override fun onAppPause() {
        input.text.clear()
        if (code == Code.SHOWN || code == Code.STARTING) expire()
        renderCode()
    }

    override fun onKeyboard(visible: Boolean) { if (visible && input.hasFocus()) Ui.revealInScroll(scroll, input, save) }

    // ------------------------------------------------------------------ le code pour le téléphone

    private fun openCode() {
        closeCode()
        code = Code.STARTING
        renderCode()
        val r = AiKeyReceiver(c, provider) { saved -> received(saved) }
        receiver = r
        r.start { url -> if (receiver === r && active) showCode(url) }
    }

    /** Affiche le code de l'adresse [url] (null : pas de Wi-Fi). */
    internal fun showCode(url: String?) {
        val qrCode = if (url == null) null else try {
            // Niveau L : un code affiché sur un écran n'est jamais abîmé ; moins de modules, plus gros.
            QrCode.encode(url, QrCode.ErrorCorrection.L)
        } catch (_: Throwable) { null }
        qr.code = qrCode
        code = if (qrCode == null) Code.NO_WIFI else Code.SHOWN
        until = SystemClock.elapsedRealtime() + AiKeyOffer.VALID_MS
        renderCode()
    }

    private fun expire() {
        code = Code.EXPIRED
        closeCode()
    }

    private fun closeCode() {
        receiver?.stop()
        receiver = null
        qr.code = null
    }

    /** Le téléphone a envoyé une clé : enregistrée ou non, ce code a servi. */
    private fun received(saved: Boolean) {
        val r = receiver
        code = Code.RECEIVED
        qr.code = null
        // La réponse au téléphone part encore : le port ne se ferme qu'un instant après.
        view.postDelayed({ r?.stop(); if (receiver === r) receiver = null }, 2000)
        renderCode()
        if (saved) afterSave() else {
            say(tr("Clé invalide ou chiffrement indisponible sur ce robot."), Ui.WARN)
            refresh()
        }
    }

    private fun renderCode() {
        val shown = code == Code.SHOWN
        qr.visibility = if (shown) View.VISIBLE else View.INVISIBLE
        qrMessage.text = when (code) {
            Code.STARTING -> tr("Préparation du code…")
            Code.SHOWN -> ""
            Code.RECEIVED -> tr("Clé reçue du téléphone.")
            Code.EXPIRED -> tr("Code expiré")
            Code.NO_WIFI -> tr("Pas de Wi-Fi") + "\n" + tr("Connectez le robot au Wi-Fi de la maison dans les Paramètres Android.")
        }
        val left = ((until - SystemClock.elapsedRealtime()) / 1000).coerceAtLeast(0)
        validTime.text = if (shown) tr("Valable encore") + " %d:%02d".format(left / 60, left % 60) else ""
        newCode.visibility = if (code == Code.STARTING) View.INVISIBLE else View.VISIBLE
    }

    // ------------------------------------------------------------------ la clé enregistrée

    private fun say(text: String, color: Int) {
        checkText = text
        checkColor = color
    }

    private fun refresh() {
        val s = AiSettings(c)
        val has = s.hasKey(provider)
        state.text = if (has) tr("Clé API enregistrée.") else tr("Aucune clé API enregistrée.")
        state.setTextColor(if (has) Ui.OK else Ui.WARN)
        val cloudOff = has && !s.cloud
        checkLine.text = when {
            checking != null -> tr("Vérification…")
            checkText.isNotEmpty() -> checkText
            cloudOff -> tr("Le traitement cloud est désactivé : l'assistant n'utilise pas encore cette clé.")
            !has -> tr("Envoyez-la depuis le téléphone, ou saisissez-la ci-dessous.")
            else -> ""
        }
        checkLine.setTextColor(if (checking == null && checkText.isNotEmpty()) checkColor else Ui.TEXT2)
        checkLine.visibility = if (checkLine.text.isEmpty()) View.GONE else View.VISIBLE
        cloudButton.visibility = if (cloudOff) View.VISIBLE else View.GONE
        verifyButton.visibility = if (has && !cloudOff) View.VISIBLE else View.GONE
        Ui.setButtonEnabled(verifyButton, checking == null)
        eraseButton.visibility = if (has) View.VISIBLE else View.GONE
    }

    private fun renderCounter() {
        val n = input.text.trim().length
        counter.text = if (n == 0) "" else tr("%d caractères", n)
        Ui.setButtonEnabled(save, n > 0 && !working)
    }

    /** Une clé vient d'être enregistrée : on le dit, et on la fait vérifier par le fournisseur si le cloud est actif. */
    private fun afterSave() {
        a.toast(tr("Clé API enregistrée."), Ui.OK)
        say("", Ui.TEXT2)
        refresh()
        if (AiSettings(c).cloud) verify()
    }

    /** Demande gratuite au fournisseur (la liste de ses modèles) : la clé est-elle acceptée ? */
    private fun verify() {
        if (checking != null || !active) return
        val s = AiSettings(c)
        s.gap(provider)?.let {
            say(AiClient.gapMessage(it, provider), Ui.WARN)
            refresh()
            return
        }
        checking = AiClient.checkKey(c, provider) { result ->
            checking = null
            val missing = result.value
            if (missing == null) say(result.error ?: tr("Réponse IA invalide ou incomplète. Réessayez."), Ui.WARN)
            else {
                val accepted = tr("Clé acceptée par %s. Le crédit du compte n'est pas vérifié.", provider.label)
                // Un modèle que la liste du compte ne contient pas sera refusé : autant le dire ici.
                if (missing.isEmpty()) say(accepted, Ui.OK)
                else say(accepted + "\n" + tr("Modèles absents de ce compte : %s", missing.joinToString(", ")), Ui.WARN)
            }
            if (active) refresh()
        }
        refresh()
    }

    private fun store() {
        if (working) return
        val value = input.text.toString().trim()
        if (value.isBlank()) return
        input.text.clear()
        a.hideKeyboard()
        working = true
        renderCounter()
        val settings = AiSettings(c)
        Thread {
            val ok = settings.saveKey(provider, value)
            a.runOnUiThread {
                working = false
                if (a.current === this) {
                    renderCounter()
                    if (ok) afterSave() else {
                        say(tr("Clé invalide ou chiffrement indisponible sur ce robot."), Ui.WARN)
                        refresh()
                    }
                }
            }
        }.apply { isDaemon = true }.start()
    }

    private fun erase() {
        if (working || !AiSettings(c).hasKey(provider)) return
        a.confirm(tr("Effacer la clé API"), tr("Les requêtes IA seront désactivées jusqu'à la saisie d'une nouvelle clé."),
            tr("Supprimer"), danger = true) {
            if (AiSettings(c).deleteKey(provider)) {
                checking?.cancel()
                checking = null
                input.text.clear()
                say("", Ui.TEXT2)
                refresh()
            } else a.toast(tr("Impossible d’effacer la clé API."), Ui.WARN)
        }
    }

    private companion object {
        const val QR_SIZE = 236
        const val TYPE_HIDDEN = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        const val TYPE_SHOWN = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }
}
