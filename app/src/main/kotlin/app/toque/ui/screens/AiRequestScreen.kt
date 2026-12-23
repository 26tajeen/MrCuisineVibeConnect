package app.toque.ui.screens

import android.text.InputFilter
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.toque.ai.AiClient
import app.toque.ai.AiSettings
import app.toque.core.ai.AiDiets
import app.toque.core.ai.AiModels
import app.toque.core.ai.AiSearch
import app.toque.core.i18n.tr
import app.toque.core.recipes.Recipe
import app.toque.ui.Icon
import app.toque.ui.MainActivity
import app.toque.ui.Screen
import app.toque.ui.Ui

/** Une demande éditable, sans historique de conversation. */
internal class AiRequestScreen(
    a: MainActivity,
    private val initial: String,
    private val original: Recipe? = null,
    private val onSearch: ((String, AiSearch?) -> Unit)? = null,
    private val automaticSearch: Boolean = false,
    /** La recette perso d'où part la modification : la proposition pourra la remplacer. */
    private val target: Recipe? = null,
) : Screen(a) {
    override val title = when {
        onSearch != null -> tr("Recherche vocale")
        original != null -> tr("Modifier avec l’IA")
        else -> tr("Créer une recette IA")
    }
    override val keepAwake get() = task != null
    private lateinit var input: EditText
    private lateinit var scroll: ScrollView
    private lateinit var status: TextView
    private lateinit var diets: TextView
    private lateinit var submit: View
    private lateinit var alternate: View
    private lateinit var micButton: View
    private lateinit var keyButton: View
    private var task: AiClient.Task? = null
    private var first = true
    private var active = false
    /** Début de la demande de recette en cours (horloge du robot), pour le temps écoulé affiché. */
    private var startedAt = 0L
    /** Chaque seconde pendant qu'une recette s'écrit : le temps qui passe montre que la demande vit toujours. */
    private val tick = object : Runnable {
        override fun run() {
            if (task == null || onSearch != null || !::status.isInitialized) return
            waitingAt(((android.os.SystemClock.elapsedRealtime() - startedAt) / 1000).toInt())
            status.postDelayed(this, 1000)
        }
    }

    override fun build(): View {
        val content = Ui.vertical(c)
        content.setPadding(Ui.u(24), Ui.u(10), Ui.u(24), Ui.u(18))
        val card = Ui.card(c)
        val info = if (original != null) tr("Votre demande et la recette affichée seront envoyées à %s. Une nouvelle version sera proposée.",
                AiSettings(c).textProvider.label)
            else if (onSearch != null) tr("Vérifiez votre demande. Toque cherchera dans les recettes du robot.")
            else tr("Décrivez le plat, les ingrédients et le nombre de personnes.")
        card.addView(Ui.text(c, info, 20f, Ui.TEXT))
        if (original != null) card.addView(Ui.text(c, original.title, 20f, Ui.ACCENT_INK, Ui.MEDIUM), Ui.lp(t = 10))
        // Création ou modification : les régimes des réglages IA s'appliquent, la personne le voit avant d'envoyer.
        diets = Ui.text(c, "", 17f, Ui.TEXT2)
        if (onSearch == null) card.addView(diets, Ui.lp(t = 8))
        input = EditText(c).apply {
            setText(initial.take(2000))
            filters = arrayOf(InputFilter.LengthFilter(2000))
            setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.uf(23f))
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.TEXT3)
            hint = tr("Votre demande")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 2
            maxLines = 4
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            background = Ui.round(Ui.SURFACE2, 16f, Ui.STROKE, 1f)
            setPadding(Ui.u(16), Ui.u(12), Ui.u(16), Ui.u(12))
        }
        // Taper ou dicter : le micro ajoute la dictée au texte déjà là.
        val field = Ui.horizontal(c, Gravity.CENTER_VERTICAL)
        field.addView(input, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        micButton = Ui.button(c, "", Ui.Style.SECONDARY, Icon.Kind.MIC, height = 64) { dictate() }
        micButton.contentDescription = tr("Dicter")
        field.addView(micButton, Ui.lp(Ui.WRAP, Ui.WRAP, l = 12))
        card.addView(field, Ui.lp(t = 12))
        status = Ui.text(c, "", 18f, Ui.TEXT2)
        card.addView(status, Ui.lp(t = 12))
        val row = Ui.horizontal(c, Gravity.CENTER_VERTICAL)
        submit = Ui.button(c, if (onSearch != null) tr("Rechercher") else if (original != null) tr("Modifier avec l’IA")
            else tr("Créer une recette IA"), Ui.Style.PRIMARY, if (onSearch != null) Icon.Kind.SEARCH else Icon.Kind.EDIT) { send() }
        row.addView(submit, Ui.lp(Ui.WRAP, Ui.WRAP, r = 12))
        alternate = Ui.button(c, if (onSearch != null) tr("Recherche locale") else tr("Annuler"), Ui.Style.SECONDARY) {
            if (task != null) {
                task?.cancel()
                task = null
                status.removeCallbacks(tick)
                status.text = cost()
                render()
            } else if (onSearch != null) finishSearch(input.text.toString().trim(), null)
            else a.back()
        }
        row.addView(alternate)
        card.addView(row, Ui.lp(t = 16))
        val more = Ui.horizontal(c, Gravity.CENTER_VERTICAL)
        // Pas de clé pour le texte : le bouton mène tout droit à la saisie de cette clé.
        keyButton = Ui.button(c, tr("Saisir la clé API"), Ui.Style.SECONDARY, height = 50) { if (task == null) access()?.open() }
        more.addView(keyButton, Ui.lp(Ui.WRAP, Ui.WRAP, r = 12))
        more.addView(Ui.button(c, tr("Assistant IA"), Ui.Style.GHOST, Icon.Kind.SETTINGS, height = 50) {
            if (task == null) a.push(SettingsScreen(a, SettingsScreen.Family.AI))
        })
        card.addView(more, Ui.lp(Ui.WRAP, Ui.WRAP, t = 10))
        content.addView(card)
        scroll = Ui.scroll(c, content)
        return scroll
    }

    override fun onShow() {
        active = true
        val chosen = AiDiets.of(AiSettings(c).diets)
        diets.text = if (chosen.isEmpty()) "" else tr("Régime pris en compte : %s", chosen.joinToString(", ") { it.label })
        diets.visibility = if (chosen.isEmpty()) View.GONE else View.VISIBLE
        status.text = cost()
        render()
        dictated?.let { text ->
            dictated = null
            val before = input.text.toString().trim()
            input.setText((if (before.isEmpty()) text else "$before $text").take(2000))
            input.setSelection(input.text.length)
        }
        if (first) {
            first = false
            if (automaticSearch && onSearch != null && access() == null)
                view.post { if (active && a.current === this && task == null) send() }
            // Modification par le texte : le champ est vide, le clavier s'ouvre tout de suite.
            else if (input.text.isEmpty() && access() == null) view.post { if (active && a.current === this) a.showKeyboard(input) }
        }
    }

    /** Ce qui manque pour envoyer la demande (cloud coupé, pas de clé du fournisseur du texte), ou null. */
    private fun access(): AiAccess? = AiAccess.of(a, AiSettings(c).textProvider)

    /** Dictée reçue pendant que l'écran de la voix était devant : posée dans le champ au retour. */
    private var dictated: String? = null

    private fun dictate() {
        if (task != null) return
        if (a.snapshot.busy || a.snapshot.jobActive) {
            a.toast(tr("Arrêtez la cuisson avant l’enregistrement."), Ui.WARN)
            return
        }
        a.hideKeyboard()
        a.push(VoiceSearchScreen(a, tr("Dicter"), tr("Dites ce qu'il faut ajouter à votre demande.")) { text ->
            dictated = text
            a.back()
        })
    }

    override fun onHide() { active = false; stop() }
    override fun onAppPause() { stop() }
    override fun onKeyboard(visible: Boolean) { if (visible && input.hasFocus()) Ui.revealInScroll(scroll, input, submit) }

    private fun cost(): String {
        val settings = AiSettings(c)
        access()?.let { return it.message }
        // La recherche part au petit modèle du fournisseur ; sans tarif documenté, pas d'estimation.
        val estimate = if (onSearch != null) AiModels.searchCost(settings.searchModel) else AiModels.recipeCost(settings.textModel)
        return if (estimate == null) "" else tr("Coût indicatif : %.4f USD", estimate)
    }

    private fun send() {
        if (!active || task != null) return
        val prompt = input.text.toString().trim()
        if (prompt.isEmpty()) { status.text = tr("Votre demande"); return }
        if (access() != null) { status.text = cost(); return }
        a.hideKeyboard()
        status.text = tr("Demande IA en cours…")
        startedAt = android.os.SystemClock.elapsedRealtime()
        if (onSearch != null) {
            val lang = a.prefs.recipeLanguage.takeUnless { it == "auto" } ?: app.toque.core.i18n.I18n.code
            task = AiClient.search(c, prompt, lang) { result ->
                task = null
                if (active && a.current === this) {
                    if (result.value != null) finishSearch(prompt, result.value)
                    else { status.text = result.error; render() }
                }
            }
        } else {
            task = AiClient.recipe(c, prompt, original) { result ->
                task = null
                status.removeCallbacks(tick)
                // Le temps mis cette fois-ci sera dit pendant l'attente de la prochaine recette.
                if (result.value != null)
                    AiSettings(c).lastRecipeSeconds = ((android.os.SystemClock.elapsedRealtime() - startedAt) / 1000).toInt()
                if (active && a.current === this) {
                    if (result.value != null) a.replace(AiProposalScreen(a, result.value, target))
                    else { status.text = result.error; render() }
                }
            }
            // Une recette met souvent une minute : l'écran le dit et compte le temps, pour qu'on n'annule pas trop tôt.
            waitingAt(0)
            status.postDelayed(tick, 1000)
        }
        render()
    }

    /** Ce que l'écran dit après [seconds] secondes d'attente d'une recette. */
    internal fun waitingAt(seconds: Int) {
        status.text = waiting(seconds, AiSettings(c).lastRecipeSeconds)
    }

    private fun finishSearch(prompt: String, spec: AiSearch?) {
        if (prompt.isEmpty()) return
        a.back()
        onSearch?.invoke(prompt, spec)
    }

    private fun stop() {
        task?.cancel()
        task = null
        if (::status.isInitialized) {
            status.removeCallbacks(tick)
            status.text = cost()
            render()
        }
    }

    private fun render() {
        input.isEnabled = task == null
        val missing = access()
        Ui.setButtonEnabled(submit, active && task == null && missing == null)
        keyButton.visibility = if (missing?.gap == AiSettings.Gap.KEY) View.VISIBLE else View.GONE
        micButton.visibility = if (AiSettings(c).speechReady) View.VISIBLE else View.GONE
        Ui.setButtonEnabled(micButton, active && task == null)
        Ui.setButtonEnabled(alternate, active)
    }

    companion object {
        /** À partir de là l'attente est dite longue, avec le temps que Toque attend encore au plus. */
        const val LONG_SECONDS = 60

        private fun clock(seconds: Int) = "%d:%02d".format(java.util.Locale.ROOT, seconds / 60, seconds % 60)

        /**
         * Ce que l'écran dit pendant qu'une recette s'écrit : le temps écoulé d'abord, puis à quoi s'attendre
         * ([lastSeconds] : le temps de la dernière recette, 0 s'il n'y en a pas eu). Le modèle ne renvoie rien
         * avant d'avoir fini : sans cela, une minute d'attente ressemble à une panne.
         */
        fun waiting(elapsedSeconds: Int, lastSeconds: Int): String {
            val head = tr("L'IA écrit la recette… %s", clock(elapsedSeconds))
            val body = if (elapsedSeconds < LONG_SECONDS)
                tr("Cela prend souvent une minute ou plus. Restez sur cet écran.") +
                    (if (lastSeconds > 0) " " + tr("La dernière fois : %s.", clock(lastSeconds)) else "")
            else tr("C'est long, mais la demande est toujours en cours. Toque attend %d minutes au plus.", AiClient.RECIPE_WAIT_MS / 60_000)
            return head + "\n" + body
        }
    }
}
