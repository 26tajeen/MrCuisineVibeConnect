package app.toque.ui.screens

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import app.toque.ai.AiSettings
import app.toque.core.ai.AiDiets
import app.toque.core.i18n.tr
import app.toque.ui.MainActivity
import app.toque.ui.Screen
import app.toque.ui.Ui

/** Régimes et intolérances du foyer : plusieurs choix possibles, joints à chaque création ou modification de recette IA. */
internal class AiDietScreen(a: MainActivity) : Screen(a) {
    override val title = tr("Régime et intolérances")

    override fun build(): View {
        val settings = AiSettings(c)
        val chosen = LinkedHashSet(settings.diets)
        val box = Ui.vertical(c)
        box.setPadding(Ui.u(24), Ui.u(6), Ui.u(24), Ui.u(18))
        val card = Ui.card(c)
        card.addView(Ui.text(c, tr("Les recettes créées ou modifiées par l'IA respectent tous les choix activés ici."), 19f, Ui.TEXT))
        card.addView(Ui.text(c, tr("L'IA peut se tromper : en cas d'allergie ou d'intolérance, vérifiez toujours vous-même les ingrédients avant de cuisiner."),
            17f, Ui.WARN).apply { setLineSpacing(0f, 1.15f) }, Ui.lp(t = 8, b = 6))
        // Deux colonnes : la liste tient presque entière à l'écran.
        val columns = Ui.horizontal(c, Gravity.TOP)
        val left = Ui.vertical(c)
        val right = Ui.vertical(c)
        val half = (AiDiets.all.size + 1) / 2
        AiDiets.all.forEachIndexed { i, diet ->
            val row = Ui.switchRow(c, diet.label, diet.id in chosen) { on ->
                if (on) chosen += diet.id else chosen -= diet.id
                settings.diets = chosen
            }
            (if (i < half) left else right).addView(row, Ui.lp(Ui.MATCH, Ui.u(54)))
        }
        columns.addView(left, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = Ui.u(28) })
        columns.addView(right, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        card.addView(columns, Ui.lp(t = 6))
        box.addView(card)
        return Ui.scroll(c, box)
    }
}
