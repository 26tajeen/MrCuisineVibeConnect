package app.toque.ui.screens

import app.toque.ai.AiClient
import app.toque.ai.AiSettings
import app.toque.core.ai.AiProvider
import app.toque.core.i18n.tr
import app.toque.ui.MainActivity

/**
 * Ce qui manque pour utiliser un fournisseur (cloud coupé, pas de clé), tel que les écrans le disent :
 * la phrase, et le bouton qui mène tout droit là où ça se règle.
 */
internal class AiAccess(private val a: MainActivity, val gap: AiSettings.Gap, val provider: AiProvider) {
    val message: String get() = AiClient.gapMessage(gap, provider)
    val action: String get() = if (gap == AiSettings.Gap.KEY) tr("Saisir la clé API") else tr("Assistant IA")
    fun open() {
        if (gap == AiSettings.Gap.KEY) a.push(AiKeyScreen(a, provider)) else a.push(SettingsScreen(a, SettingsScreen.Family.AI))
    }

    companion object {
        /** Le premier manque parmi [providers] (dans l'ordre donné), ou null : tout est prêt. */
        fun of(a: MainActivity, vararg providers: AiProvider): AiAccess? {
            val s = AiSettings(a)
            for (p in providers) s.gap(p)?.let { return AiAccess(a, it, p) }
            return null
        }
    }
}
