package app.toque.ui.screens

import android.Manifest
import android.animation.ValueAnimator
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.toque.ai.AiClient
import app.toque.ai.AiSettings
import app.toque.core.i18n.tr
import app.toque.core.machine.Snapshot
import app.toque.core.voice.VoiceClip
import app.toque.core.voice.VoicePcm
import app.toque.ui.Icon
import app.toque.ui.KnobFocus
import app.toque.ui.MainActivity
import app.toque.ui.Screen
import app.toque.ui.TouchWatch
import app.toque.ui.Ui
import app.toque.voice.VoiceAudio

/**
 * Prise de voix courte (recherche, ou demande de modification d'une recette) : un micro, une ligne qui
 * dit où on en est, une phrase d'aide. La prise démarre à l'ouverture, se termine seule après la parole
 * (ou d'un appui sur le micro) et part à la transcription ; rien d'autre à l'écran, sauf le bouton dont
 * la personne a besoin à ce moment-là.
 */
class VoiceSearchScreen(
    a: MainActivity,
    screenTitle: String? = null,
    prompt: String? = null,
    private val onTranscript: (String) -> Unit,
) : Screen(a) {
    override val title = screenTitle ?: tr("Recherche vocale")
    override val keepAwake get() = recording != null || request != null
    private val prompt = prompt ?: tr("Dites ce que vous aimeriez cuisiner.")
    private var firstShow = true
    private var active = false
    private var busy = false
    private var permissionPending = false
    private var recording: VoiceAudio.Task? = null
    private var clip: VoiceClip? = null
    private var request: AiClient.Task? = null
    /** Ce qui vient de mal se passer, à la place de la ligne d'état, jusqu'à la prise suivante. */
    private var notice: String? = null
    private var noticeColor = Ui.WARN
    private lateinit var orb: MicOrb
    private lateinit var micIcon: Icon
    private lateinit var mic: FrameLayout
    private lateinit var status: TextView
    private lateinit var hint: TextView
    private lateinit var sendButton: View
    private lateinit var settingsButton: View
    private lateinit var keyButton: View
    private lateinit var controls: List<View>
    private val knob by lazy {
        KnobFocus(view, object : KnobFocus.Slots {
            override val size get() = controls.size
            override fun start() = controls.indexOfFirst { it.visibility == View.VISIBLE && it.isEnabled }
            override fun usable(i: Int) = controls[i].let { it.visibility == View.VISIBLE && it.isEnabled }
            override fun mark(i: Int, on: Boolean) = KnobFocus.frame(controls[i], on, if (controls[i] === mic) MIC_SIZE / 2f else 32f)
            override fun activate(i: Int) { controls[i].performClick() }
        })
    }

    override fun build(): View {
        val root = Ui.vertical(c, Gravity.CENTER_HORIZONTAL)
        root.setPadding(Ui.u(24), Ui.u(10), Ui.u(24), Ui.u(18))
        val card = Ui.card(c)
        card.gravity = Gravity.CENTER
        orb = MicOrb(c)
        micIcon = Icon(c, Icon.Kind.MIC, Ui.ON_ACCENT)
        mic = FrameLayout(c).apply {
            addView(orb, Ui.flp())
            addView(micIcon, Ui.flp(Ui.u(58), Ui.u(58), Gravity.CENTER))
            setOnClickListener { if (recording != null) finishRecording() else requestRecord() }
        }
        card.addView(mic, Ui.lp(Ui.u(MIC_SIZE), Ui.u(MIC_SIZE)))
        status = Ui.text(c, "", 27f, Ui.TEXT, Ui.MEDIUM).apply { gravity = Gravity.CENTER }
        card.addView(status, Ui.lp(t = 2, l = 40, r = 40))
        hint = Ui.text(c, "", 19f, Ui.TEXT2).apply { gravity = Gravity.CENTER }
        card.addView(hint, Ui.lp(t = 8, l = 40, r = 40))
        // Un seul bouton à la fois, et seulement quand il sert : envoyer la prise, ou ouvrir les réglages IA.
        val buttons = FrameLayout(c)
        sendButton = Ui.button(c, tr("Envoyer"), Ui.Style.PRIMARY, Icon.Kind.CHECK, height = 60) { transcribe() }
        settingsButton = Ui.button(c, tr("Assistant IA"), Ui.Style.SECONDARY, Icon.Kind.SETTINGS, height = 60) {
            a.push(SettingsScreen(a, SettingsScreen.Family.AI))
        }
        // Pas de clé pour la voix : le bouton mène tout droit à la saisie de cette clé.
        keyButton = Ui.button(c, tr("Saisir la clé API"), Ui.Style.PRIMARY, height = 60) { access()?.open() }
        buttons.addView(sendButton, Ui.flp(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
        buttons.addView(settingsButton, Ui.flp(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
        buttons.addView(keyButton, Ui.flp(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
        card.addView(buttons, Ui.lp(Ui.MATCH, Ui.u(64), t = 16))
        controls = listOf(mic, sendButton, settingsButton, keyButton)
        root.addView(card, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        return TouchWatch(c) { knob.hide() }.apply { addView(root, Ui.flp()) }
    }

    override fun onShow() {
        active = true
        busy = a.snapshot.busy || a.snapshot.jobActive
        reset()
        if (firstShow) {
            firstShow = false
            view.post { if (active && a.current === this) requestRecord() }
        }
    }

    override fun onHide() {
        active = false
        reset()
    }

    override fun onAppPause() { reset() }

    override fun onSnapshot(s: Snapshot) {
        val nowBusy = s.busy || s.jobActive
        if (busy != nowBusy) {
            busy = nowBusy
            reset()
        }
    }

    override fun onKnob(delta: Int): Boolean {
        knob.turn(delta)
        return true
    }

    override fun onKnobPress(): Boolean {
        knob.press()
        return true
    }

    /** Ce qui manque pour transcrire (cloud coupé, pas de clé du fournisseur de la voix), ou null. */
    private fun access(): AiAccess? = AiAccess.of(a, AiSettings(c).speechProvider)

    private fun requestRecord() {
        if (!active || busy || recording != null || permissionPending || request != null || access() != null) return
        if (c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permissionPending = true
            render()
            a.withMicrophone { ok ->
                permissionPending = false
                if (!active || a.current !== this) return@withMicrophone
                if (ok) requestRecord() else {
                    warn(tr("Accès au microphone refusé."))
                    render()
                }
            }
            return
        }
        clip = null
        notice = null
        orb.level = 0f
        orb.elapsed = 0f
        recording = VoiceAudio.record(AiSettings(c).sensitivity.toDouble(), autoStop = true, onLevel = { seconds, peak ->
            if (recording?.stopping == false && active) {
                // Échelle logarithmique : la voix reste visible même quand le micro est peu sensible.
                orb.level = ((VoicePcm.dbfs(peak) + 60) / 60f).coerceIn(0f, 1f)
                orb.elapsed = (seconds / VoiceAudio.MAX_SECONDS).toFloat().coerceIn(0f, 1f)
            }
        }) { result ->
            recording = null
            when {
                result == null -> warn(tr("Impossible d’enregistrer le microphone."), Ui.DANGER)
                result.quiet -> warn(tr("Signal très faible. Rapprochez-vous du microphone."))
                else -> {
                    clip = result
                    if (AiSettings(c).automatic) transcribe()
                }
            }
            render()
        }
        render()
    }

    /** Appui sur le micro pendant la prise : elle s'arrête là, le niveau s'ajuste, puis elle part. */
    private fun finishRecording() {
        val task = recording ?: return
        if (task.stopping) return
        task.stop()
        render()
    }

    private fun transcribe() {
        val take = clip ?: return
        if (!active || busy || recording != null || request != null) return
        if (access() != null) {
            render()
            return
        }
        notice = null
        request = AiClient.transcribe(c, take) done@{ result ->
            request = null
            if (!active || a.current !== this) return@done
            val text = result.value
            if (text == null) {
                // La prise reste : « Envoyer » la renvoie, le micro en fait une autre.
                warn(result.error ?: tr("Réponse IA invalide ou incomplète. Réessayez."))
                render()
            } else {
                clip = null
                onTranscript(text)
            }
        }
        render()
    }

    private fun warn(text: String, color: Int = Ui.WARN) {
        notice = text
        noticeColor = color
    }

    private fun reset() {
        request?.cancel()
        request = null
        recording?.cancel()
        recording = null
        clip = null
        notice = null
        if (!::status.isInitialized) return
        knob.reset()
        orb.level = 0f
        orb.elapsed = 0f
        render()
    }

    private fun say(text: String, color: Int, help: String = "") {
        status.text = text
        status.setTextColor(color)
        hint.text = help
    }

    private fun render() {
        val missing = access()
        val ready = missing == null
        val capturing = recording?.stopping == false
        val working = recording?.stopping == true || request != null
        val waiting = clip != null && !capturing && !working
        val usable = active && !busy && ready && !permissionPending && !working
        orb.mode = when {
            capturing -> MicOrb.Mode.LISTENING
            working -> MicOrb.Mode.WORKING
            usable -> MicOrb.Mode.IDLE
            else -> MicOrb.Mode.OFF
        }
        micIcon.color = if (orb.mode == MicOrb.Mode.IDLE || orb.mode == MicOrb.Mode.LISTENING) Ui.ON_ACCENT else Ui.TEXT2
        mic.isEnabled = usable
        mic.isClickable = usable
        mic.contentDescription = if (capturing) tr("Arrêter l’enregistrement") else tr("Démarrer l’enregistrement")
        when {
            busy -> say(tr("Arrêtez la cuisson avant l’enregistrement."), Ui.WARN)
            missing != null -> say(missing.message, Ui.WARN)
            capturing -> say(tr("Je vous écoute…"), Ui.TEXT, tr("Touchez le micro quand vous avez terminé."))
            working -> say(tr("Un instant…"), Ui.TEXT)
            notice != null -> {
                // Un refus du service tient en deux parties : qui refuse et pourquoi en grand, ce que le service en dit en petit.
                val lines = notice!!.split('\n', limit = 2)
                val again = tr("Touchez le micro pour recommencer.")
                say(lines[0], noticeColor, if (lines.size > 1) lines[1] + "\n" + again else again)
            }
            waiting -> say(tr("Enregistrement terminé"), Ui.TEXT, tr("Touchez le micro pour recommencer."))
            else -> say(tr("Touchez le micro pour parler"), Ui.TEXT, prompt)
        }
        sendButton.visibility = if (waiting && ready && !busy) View.VISIBLE else View.GONE
        settingsButton.visibility = if (missing?.gap == AiSettings.Gap.CLOUD && !busy) View.VISIBLE else View.GONE
        keyButton.visibility = if (missing?.gap == AiSettings.Gap.KEY && !busy) View.VISIBLE else View.GONE
        val selected = controls.getOrNull(knob.index)
        if (selected != null && (!selected.isEnabled || selected.visibility != View.VISIBLE)) knob.reset()
    }

    private companion object {
        const val MIC_SIZE = 210
    }
}

/**
 * Le micro : un disque de la couleur d'accent. Pendant la prise, un halo suit la voix et un anneau montre
 * le temps écoulé ; pendant le traitement, un arc tourne. Animé seulement dans ces deux états.
 */
internal class MicOrb(c: Context) : View(c) {
    enum class Mode { IDLE, LISTENING, WORKING, OFF }

    var mode = Mode.OFF
        set(v) {
            if (v == field) return
            field = v
            sync()
        }
    /** Niveau de la voix, de 0 à 1 ; le halo le rejoint en douceur (d'un coup tant que rien n'est animé). */
    var level = 0f
        set(v) {
            field = v
            if (!pulse.isStarted && shown != v) {
                shown = v
                invalidate()
            }
        }
    /** Part de la durée maximale déjà écoulée, de 0 à 1. */
    var elapsed = 0f
    private var shown = 0f
    private var turn = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val pulse: ValueAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1100
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            turn = it.animatedValue as Float
            shown += (level - shown) * 0.2f
            invalidate()
        }
    }

    private fun sync() {
        val run = isAttachedToWindow && (mode == Mode.LISTENING || mode == Mode.WORKING)
        if (run && !pulse.isStarted) pulse.start() else if (!run && pulse.isStarted) pulse.cancel()
        if (mode != Mode.LISTENING) shown = 0f else if (!run) shown = level
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        sync()
    }

    override fun onDetachedFromWindow() {
        pulse.cancel()
        super.onDetachedFromWindow()
    }

    private fun tint(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha shl 24)

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val core = Ui.uf(60f)
        paint.style = Paint.Style.FILL
        if (mode == Mode.LISTENING) {
            paint.color = tint(Ui.ACCENT, 0x24)
            canvas.drawCircle(cx, cy, core + Ui.uf(14f) + shown * Ui.uf(30f), paint)
            paint.color = tint(Ui.ACCENT, 0x48)
            canvas.drawCircle(cx, cy, core + Ui.uf(6f) + shown * Ui.uf(16f), paint)
        }
        paint.color = if (mode == Mode.IDLE || mode == Mode.LISTENING) Ui.ACCENT else Ui.SURFACE3
        canvas.drawCircle(cx, cy, core, paint)
        if (mode == Mode.LISTENING || mode == Mode.WORKING) {
            val r = core - Ui.uf(7f)
            box.set(cx - r, cy - r, cx + r, cy + r)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = Ui.uf(4f)
            paint.strokeCap = Paint.Cap.ROUND
            if (mode == Mode.LISTENING) {
                paint.color = tint(Ui.ON_ACCENT, 0x99)
                if (elapsed > 0f) canvas.drawArc(box, -90f, 360f * elapsed, false, paint)
            } else {
                paint.color = Ui.ACCENT
                canvas.drawArc(box, turn * 360f - 90f, 100f, false, paint)
            }
        }
    }
}
