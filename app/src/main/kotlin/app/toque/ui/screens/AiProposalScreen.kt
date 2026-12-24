package app.toque.ui.screens

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import app.toque.ai.AiSettings
import app.toque.core.ai.AiRecipes
import app.toque.core.i18n.tr
import app.toque.core.recipes.Recipe
import app.toque.ui.Icon
import app.toque.ui.MainActivity
import app.toque.ui.Screen
import app.toque.ui.Ui

/**
 * La réponse IA reste un brouillon ; l'éditeur existant est le seul chemin vers l'enregistrement.
 * [target] : la recette perso d'où part la modification. La proposition peut alors la remplacer, sur demande
 * seulement : par défaut elle devient une nouvelle recette.
 */
internal class AiProposalScreen(a: MainActivity, private val draft: Recipe, private val target: Recipe? = null) : Screen(a) {
    override val title = tr("Proposition de recette")
    override fun build(): View {
        val root = Ui.vertical(c)
        root.setPadding(Ui.u(24), Ui.u(6), Ui.u(24), Ui.u(16))
        val top = Ui.horizontal(c, Gravity.CENTER_VERTICAL)
        top.addView(Ui.text(c, draft.title, 28f, Ui.TEXT, Ui.MEDIUM), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        top.addView(Ui.chip(c, tr("Générée par IA"), Icon.Kind.INFO), Ui.lp(Ui.WRAP, Ui.WRAP, l = 12))
        root.addView(top)
        root.addView(Ui.text(c, tr("%d pers.", draft.servings) + " · ${draft.totalMinutes} min", 19f, Ui.TEXT2), Ui.lp(b = 10))
        val body = Ui.horizontal(c, Gravity.TOP)
        val ingredients = Ui.card(c)
        ingredients.addView(Ui.text(c, tr("Ingrédients"), 23f, Ui.TEXT, Ui.MEDIUM))
        draft.allIngredients.forEach { ingredients.addView(Ui.text(c, it.display, 20f, Ui.TEXT), Ui.lp(t = 10)) }
        val steps = Ui.card(c)
        steps.addView(Ui.text(c, tr("Étapes"), 23f, Ui.TEXT, Ui.MEDIUM))
        draft.steps.forEachIndexed { index, step ->
            steps.addView(Ui.text(c, "${index + 1}. ${step.text}", 20f, Ui.TEXT), Ui.lp(t = 12))
            step.machine?.let { steps.addView(Ui.text(c, it.summary, 19f, Ui.ACCENT_INK, Ui.MEDIUM), Ui.lp(t = 5)) }
            step.weigh?.let { steps.addView(Ui.text(c, "${it.grams} g · ${it.label}", 19f, Ui.COOL), Ui.lp(t = 5)) }
        }
        body.addView(Ui.scroll(c, ingredients), LinearLayout.LayoutParams(0, Ui.MATCH, 0.42f).apply { rightMargin = Ui.u(14) })
        body.addView(Ui.scroll(c, steps), LinearLayout.LayoutParams(0, Ui.MATCH, 0.58f))
        root.addView(body, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        val buttons = Ui.horizontal(c)
        // Changer la proposition : en le disant (si la voix est prête) ou en l'écrivant.
        if (AiSettings(c).speechReady) buttons.addView(Ui.button(c, tr("Modifier par la voix"), Ui.Style.SECONDARY, Icon.Kind.MIC, height = 62, textSize = 18f, padH = 14) {
            if (a.snapshot.busy || a.snapshot.jobActive) {
                a.toast(tr("Arrêtez la cuisson avant l’enregistrement."), Ui.WARN)
            } else a.push(VoiceSearchScreen(a, tr("Modifier par la voix"), tr("Dites ce qu'il faut changer dans la recette.")) { text ->
                a.replace(AiRequestScreen(a, text, original = draft, target = target))
            })
        }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = Ui.u(12) })
        buttons.addView(Ui.button(c, tr("Modifier par le texte"), Ui.Style.SECONDARY, Icon.Kind.EDIT, height = 62, textSize = 18f, padH = 14) {
            a.push(AiRequestScreen(a, "", original = draft, target = target))
        }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = Ui.u(12) })
        buttons.addView(Ui.button(c, tr("Vérifier et enregistrer"), Ui.Style.PRIMARY, Icon.Kind.CHECK, height = 62, textSize = 18f, padH = 14) {
            val problem = AiRecipes.problem(draft)
            if (problem != null) a.toast(problem, Ui.WARN)
            else if (target != null && a.app.recipes.get(target.id) != null) askWhere(target)
            else a.replace(RecipeEditScreen(a, draft, isNew = true))
        }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        root.addView(buttons, Ui.lp(t = 12))
        return root
    }

    /**
     * Une recette perso a été modifiée : nouvelle recette (le choix mis en avant, celui de la molette) ou
     * remplacement de l'ancienne. Dans les deux cas l'éditeur s'ouvre, rien n'est encore enregistré.
     */
    private fun askWhere(target: Recipe) {
        val card = Ui.card(a, 28f, Ui.SURFACE2)
        card.setPadding(Ui.u(32), Ui.u(28), Ui.u(32), Ui.u(26))
        card.addView(Ui.text(a, tr("Enregistrer la proposition"), 26f, Ui.TEXT, Ui.MEDIUM))
        card.addView(Ui.text(a, tr("Elle peut devenir une nouvelle recette, ou remplacer « %s » : l'ancienne version est alors perdue.", target.title),
            19f, Ui.TEXT2).apply { setLineSpacing(0f, 1.2f) }, Ui.lp(t = 16, b = 26))
        fun asNew() {
            a.closeOverlay()
            a.replace(RecipeEditScreen(a, draft, isNew = true))
        }
        val row = Ui.horizontal(a, Gravity.END or Gravity.CENTER_VERTICAL)
        row.addView(Ui.button(a, tr("Annuler"), Ui.Style.GHOST, height = 60, textSize = 18f, padH = 16) { a.closeOverlay() })
        row.addView(Ui.spacer(a, w = 12))
        row.addView(Ui.button(a, tr("Remplacer la recette"), Ui.Style.SECONDARY, height = 60, textSize = 18f, padH = 16) {
            a.closeOverlay()
            a.replace(RecipeEditScreen(a, AiRecipes.replacing(target, draft), isNew = false, replaces = true))
        })
        row.addView(Ui.spacer(a, w = 12))
        row.addView(Ui.button(a, tr("Nouvelle recette"), Ui.Style.PRIMARY, Icon.Kind.CHECK, height = 60, textSize = 18f, padH = 16) { asNew() })
        card.addView(row)
        a.showOverlay(card, 780)
        a.overlayKnob = MainActivity.OverlayKnob({ }, { asNew() })
    }
}
