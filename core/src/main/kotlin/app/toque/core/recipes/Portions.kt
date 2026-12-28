package app.toque.core.recipes

import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * Recette pour un autre nombre de personnes. Pour qu'elle reste bonne :
 *
 * - tout ce qui se pèse ou se mesure suit la même proportion (liste d'ingrédients, pesées des
 *   étapes, « 500 g d'eau » dans le texte), arrondi comme on l'écrirait à la main (2,5 g ; 65 g ;
 *   340 g ; 1 250 g), avec le même arrondi partout pour que la liste et les étapes concordent ;
 * - ce qui se compte (œufs, gousses, cuillères) s'arrondit au ½, ou au ¼ pour les petites
 *   cuillerées ; jamais moins d'un demi ;
 * - temps, vitesses et températures ne changent pas : la machine reste réglée comme la recette
 *   testée, et l'écran rappelle de surveiller la cuisson ;
 * - de moitié au double de la recette seulement : au-delà, la cuisson n'a plus grand-chose à voir.
 */
object Portions {
    /** Liquide au maximum dans le bol (notice du SKMC 1200, à vitesse 10). */
    const val BOWL_MAX_G = 2500

    /** « 4 pers. », ou « 6 pots » quand la recette ne compte pas des personnes ([unit]). */
    fun label(n: Int, unit: String): String = if (unit.isBlank()) tr("%d pers.", n) else "$n $unit"

    /**
     * Bol peut-être trop rempli : la recette (pour [people] personnes, prévue pour [base]) est agrandie
     * et ses ingrédients pèsent plus que [BOWL_MAX_G]. [totalGrams] : voir [totalGrams].
     */
    fun bowlTooFull(people: Int, base: Int, totalGrams: Int): Boolean = people > base && totalGrams > BOWL_MAX_G

    /** Nombres de personnes proposés pour une recette prévue pour [base] personnes. */
    fun range(base: Int): IntRange = if (base <= 0) IntRange.EMPTY else maxOf(1, ceil(base / 2.0).toInt())..base * 2

    private val METRIC = mapOf("g" to 1.0, "mg" to 0.001, "kg" to 1000.0, "ml" to 1.0, "cl" to 10.0, "dl" to 100.0, "l" to 1000.0)
    private val GLYPHS = listOf(0.25 to "¼", 0.5 to "½", 0.75 to "¾")

    /** Poids ou volume (g ou ml) arrondi comme dans une recette écrite à la main. */
    fun roundMass(v: Double): Double {
        val step = when {
            v < 5 -> 0.5
            v < 20 -> 1.0
            v < 250 -> 5.0
            v < 1000 -> 10.0
            else -> 25.0
        }
        return maxOf(step, Math.round(v / step) * step)
    }

    /** Pesée de la balance (grammes entiers). */
    fun roundGrams(g: Double): Int = roundMass(g).roundToLong().toInt().coerceIn(1, RecipeAdjustments.MAX_GRAMS)

    /** Œufs, gousses, cuillerées… : au ½ (au ¼ pour moins d'une cuillerée), au moins ½. */
    fun roundCount(v: Double, pieces: Boolean): Double {
        val step = when {
            v >= 3 -> if (pieces) 1.0 else 0.5
            v < 1 && !pieces -> 0.25
            else -> 0.5
        }
        val min = if (pieces) 0.5 else 0.25
        return maxOf(min, Math.round(v / step) * step)
    }

    /** « (60 g) » dans le nom d'un ingrédient ; un poids « de chacun » (« (de 100 g) ») ne change pas. */
    fun scaleName(name: String, f: Double): String =
        PAREN.replace(name) { m ->
            if (m.groupValues[1].isNotEmpty()) m.value
            else m.value.replace(m.groupValues[2], roundGrams(m.groupValues[2].filter(Char::isDigit).toInt() * f).toString())
        }

    private val PAREN = Regex("\\(\\s*(de\\s+)?(\\d{1,3}(?:[ \\u00A0\\u202F]\\d{3})+|\\d+)\\s*g\\s*\\)", RegexOption.IGNORE_CASE)

    /** La quantité [qty] de [unit] multipliée par [f], écrite comme la recette l'écrivait. Null : pas un nombre. */
    fun scaleQty(qty: String, unit: String, f: Double, language: String = ""): String? {
        val q = QuantityLinks.parse(qty) ?: return null
        val comma = separator(qty, language)
        val u = METRIC[unit.trim().lowercase()]
        if (u != null) {
            val scaled = roundMass(q * u * f) / u
            return decimal(scaled, comma)
        }
        return glyphs(roundCount(q * f, pieces = unit.isBlank()), comma)
    }

    /**
     * Toutes les quantités d'un texte d'étape, multipliées par [f] :
     * - poids et volumes métriques (« 500 g », « 1,5 l », « ½ l ») ;
     * - mesures culinaires sans ambiguïté (« 2 tbsp », « ½ tsp », « 2 c. à s. », « 1 cup », « 2 EL ») ;
     * - ingrédients comptés reconnus dans [ingredients] (« 4 eggs », « 2 large eggs », « 2 gousses d'ail »),
     *   avec le même arrondi que la liste d'ingrédients.
     */
    fun scaleText(text: String, f: Double, language: String = "", ingredients: List<Ingredient> = emptyList()): String {
        val afterMetric = AMOUNT.replace(text) { m ->
            val n = QuantityLinks.parse(m.groupValues[1]) ?: return@replace m.value
            val u = METRIC[m.groupValues[2].lowercase()] ?: return@replace m.value
            val comma = separator(m.groupValues[1], language)
            val scaled = roundMass(n * u * f) / u
            val number = if (u == 1.0 && scaled >= 1000 && THOUSANDS.containsMatchIn(m.groupValues[1])) {
                val s = decimal(scaled, comma)
                s.reversed().chunked(3).joinToString(m.groupValues[1].first { !it.isDigit() }.toString()).reversed()
            } else decimal(scaled, comma)
            number + m.value.substring(m.groupValues[1].length)
        }
        val afterCulinary = scaleCulinaryText(afterMetric, f, language)
        return if (ingredients.isEmpty()) afterCulinary else scaleCountedText(afterCulinary, f, language, ingredients)
    }

    /** Le nombre écrit [written] d'une mesure comptée, multiplié par [f] avec le même arrondi que [scaleQty]. */
    private fun scaleCountNum(written: String, pieces: Boolean, f: Double, language: String): String {
        val n = QuantityLinks.parse(written)?.takeIf { it > 0 } ?: return written
        return glyphs(roundCount(n * f, pieces = pieces), separator(written, language))
    }

    private fun scaleCulinaryText(text: String, f: Double, language: String): String {
        fun replaceMatch(m: MatchResult): String {
            val qtyStr = m.groupValues[1]
            val gap = m.groupValues[2]
            val unit = m.groupValues[3]
            val fromVal = QuantityLinks.parse(qtyStr) ?: return m.value
            val scaled = scaleCountNum(qtyStr, false, f, language)
            val toVal = QuantityLinks.parse(scaled) ?: fromVal
            val agreedUnit = agreePhrase(unit, fromVal, toVal, language)
            return scaled + gap + agreedUnit
        }
        val step1 = CULINARY_CI.replace(text, ::replaceMatch)
        return CULINARY_CS.replace(step1, ::replaceMatch)
    }

    /**
     * Met à l'échelle les ingrédients comptés écrits dans une étape (« Add 4 eggs », « 2 large eggs »,
     * « 2 cloves of garlic », « 2 gousses d'ail ») lorsqu'ils correspondent à un ingrédient compté
     * de la liste, sans toucher aux durées, températures, dimensions ni réglages machine.
     */
    private fun scaleCountedText(text: String, f: Double, language: String, ingredients: List<Ingredient>): String {
        val pl = text.any { it in POLISH_CHARS } || ingredients.any { it.name.any { c -> c in POLISH_CHARS } }
        data class CountedIng(val nouns: Set<String>, val unitForms: Set<String>, val maxQty: Double, val pieces: Boolean)
        val raw = ArrayList<CountedIng>()
        for (item in ingredients) {
            val i = QuantityLinks.split(item)
            if (i.qty.isBlank() || !isCount(i.unit)) continue
            val uNorm = i.unit.trim()
            if (uNorm.isNotEmpty() && isCulinaryUnit(uNorm)) continue
            val q = QuantityLinks.parse(i.qty) ?: continue
            if (q <= 0.0) continue
            val kw = StepIngredients.keywords(i.name)
            val nouns = HashSet<String>()
            StepIngredients.head(i.name, pl)?.let { addWordForms(it, nouns, pl) }
            // En anglais/allemand le nom principal est souvent le dernier mot (« large free-range eggs », « red onions »).
            kw.lastOrNull { it.length >= 3 && !isContainerWord(it) }?.let { addWordForms(it, nouns, pl) }
            if (nouns.isEmpty()) continue
            val unitForms = HashSet<String>()
            if (uNorm.isNotEmpty()) {
                for (w in QuantityLinks.norm(uNorm).split(' ')) if (w.length >= 2) addWordForms(w, unitForms, pl)
            }
            for (w in kw) if (isContainerWord(w)) addWordForms(w, unitForms, pl)
            raw += CountedIng(nouns, unitForms, q, pieces = uNorm.isEmpty())
        }
        if (raw.isEmpty()) return text

        // Regroupe les quantités d'un même ingrédient réparti dans plusieurs groupes (ex. 2 œufs + 2 œufs = 4).
        val merged = raw.map { entry ->
            val total = raw.filter { other -> other.nouns.any { it in entry.nouns } }.sumOf { it.maxQty }
            entry.copy(maxQty = total)
        }

        val out = StringBuilder(text.length + 16)
        var cursor = 0
        for (m in COUNT_CANDIDATE.findAll(text)) {
            if (m.range.first < cursor) continue
            val qtyStr = m.groupValues[1]
            val qtyVal = QuantityLinks.parse(qtyStr) ?: continue
            if (qtyVal <= 0.0) continue

            // Ignore un nombre précédé de « step », « speed », « vitesse », « n° », etc.
            if (precededByNonIngredient(text, m.range.first)) continue

            // Scanne jusqu'à 4 mots après le nombre (en s'arrêtant à la ponctuation ou à une conjonction).
            val tailStart = m.range.last + 1
            if (tailStart >= text.length || !text[tailStart].isWhitespace()) continue
            val tokens = scanFollowingTokens(text, tailStart, maxWords = 4)
            if (tokens.isEmpty()) continue
            val firstNorm = QuantityLinks.norm(tokens[0].raw)
            if (firstNorm.isEmpty() || firstNorm in NON_INGREDIENT_UNITS || isCulinaryUnit(tokens[0].raw) ||
                METRIC.containsKey(firstNorm) || tokens[0].raw.startsWith("°")) continue

            // Cherche un ingrédient compté correspondant dans les 4 mots suivants.
            var matched: CountedIng? = null
            var nounTokenIdx = -1
            var unitTokenIdx = -1
            var prepBeforeNoun = false
            for (ing in merged) {
                if (qtyVal > ing.maxQty * 1.02) continue
                // Cas 1 : mot d'unité/contenant en position 0 (« 2 cloves of garlic », « 2 gousses d'ail »).
                val firstForms = wordForms(firstNorm, pl)
                if (ing.unitForms.isNotEmpty() && firstForms.any { it in ing.unitForms }) {
                    val hasNoun = tokens.drop(1).any { t -> wordForms(QuantityLinks.norm(t.raw), pl).any { it in ing.nouns } }
                    if (hasNoun || tokens.size == 1) {
                        matched = ing
                        unitTokenIdx = 0
                        break
                    }
                }
                // Cas 2 : nom principal dans les mots suivants (« 4 eggs », « 2 large free-range eggs », « 2 of the eggs »).
                var sawPrep = false
                for (ti in tokens.indices) {
                    val norm = QuantityLinks.norm(tokens[ti].raw)
                    if (norm in PREP_STOP) {
                        if (ti == 0 && norm in PARTITIVE_PREP) sawPrep = true
                        continue
                    }
                    if (wordForms(norm, pl).any { it in ing.nouns }) {
                        matched = ing
                        nounTokenIdx = ti
                        prepBeforeNoun = sawPrep
                        break
                    }
                }
                if (matched != null) break
            }
            if (matched == null) continue

            val scaled = scaleCountNum(qtyStr, matched.pieces, f, language)
            val toVal = QuantityLinks.parse(scaled) ?: qtyVal

            // Accorde le mot d'unité (ex. « cloves » → « clove ») ou le nom principal (ex. « eggs » → « egg »).
            val targetIdx = if (unitTokenIdx >= 0) unitTokenIdx else if (!prepBeforeNoun) nounTokenIdx else -1
            if (targetIdx >= 0) {
                val tok = tokens[targetIdx]
                val agreed = agreeWord(tok.raw, qtyVal, toVal, language)
                out.append(text, cursor, m.range.first)
                out.append(scaled)
                out.append(text, m.range.last + 1, tok.start)
                out.append(agreed)
                cursor = tok.end
            } else {
                out.append(text, cursor, m.range.first)
                out.append(scaled)
                cursor = m.range.last + 1
            }
        }
        if (cursor == 0) return text
        out.append(text, cursor, text.length)
        return out.toString()
    }

    private data class WordToken(val raw: String, val start: Int, val end: Int)

    private fun scanFollowingTokens(text: String, from: Int, maxWords: Int): List<WordToken> {
        val out = ArrayList<WordToken>(maxWords)
        var i = from
        val n = text.length
        while (i < n && out.size < maxWords) {
            while (i < n && text[i].isWhitespace()) i++
            if (i >= n) break
            val ch = text[i]
            if (ch in ",.;:!?()[]{}/") break
            val start = i
            while (i < n && !text[i].isWhitespace() && text[i] !in ",.;:!?()[]{}/") i++
            val raw = text.substring(start, i)
            val norm = QuantityLinks.norm(raw)
            if (out.isNotEmpty() && norm in CLAUSE_BREAK) break
            // Gère les élisions françaises après un contenant (« 2 gousses d'ail » → « ail »).
            val apos = raw.indexOfFirst { it == '\'' || it == '’' }
            if (out.isNotEmpty() && apos in 1 until raw.length - 1 && raw.substring(0, apos).lowercase() == "d") {
                out += WordToken(raw.substring(apos + 1), start + apos + 1, i)
            } else {
                out += WordToken(raw, start, i)
            }
        }
        return out
    }

    private fun precededByNonIngredient(text: String, start: Int): Boolean {
        var i = start - 1
        while (i >= 0 && text[i].isWhitespace()) i--
        if (i < 0) return false
        if (text[i] == '#' || text[i] == '°') return true
        val end = i + 1
        while (i >= 0 && (text[i].isLetter() || text[i] == '.' || text[i] == '°')) i--
        val prev = QuantityLinks.norm(text.substring(i + 1, end))
        return prev in NON_INGREDIENT_PREFIX
    }

    private fun wordForms(w: String, pl: Boolean): Set<String> = HashSet<String>(6).also { addWordForms(w, it, pl) }

    private fun addWordForms(w: String, out: MutableSet<String>, pl: Boolean) {
        if (w.isEmpty()) return
        out += w
        if (w.length > 3) {
            if (w.endsWith("ies")) out += w.dropLast(3) + "y"
            if (w.endsWith("ves")) { out += w.dropLast(3) + "f"; out += w.dropLast(3) + "fe" }
            if (w.endsWith("es")) out += w.dropLast(2)
            if (w.endsWith("s") || w.endsWith("x") || w.endsWith("n")) out += w.dropLast(1)
            if (w.endsWith("en")) out += w.dropLast(2)
        }
        if (pl && w.length >= 5 && w.last() in "aeiyuo") out += w.dropLast(1)
    }

    private fun isContainerWord(w: String): Boolean {
        if (w in COUNT_CONTAINERS) return true
        if (w.length > 3 && (w.endsWith("s") || w.endsWith("x")) && w.dropLast(1) in COUNT_CONTAINERS) return true
        if (w.length > 4 && w.endsWith("es") && w.dropLast(2) in COUNT_CONTAINERS) return true
        return false
    }

    private fun isCulinaryUnit(u: String): Boolean {
        val t = u.trim()
        return CULINARY_UNIT_CI.matches(t) || t == "EL" || t == "TL"
    }

    private fun agreePhrase(phrase: String, from: Double, to: Double, language: String): String {
        val lang = (language.ifBlank { I18n.code }).lowercase()
        if (lang.startsWith("fr")) return agree(phrase, from, to, language)
        if (lang.startsWith("en")) {
            val sp = phrase.indexOf(' ')
            return if (sp < 0) agreeWordEn(phrase, from, to) else agreeWordEn(phrase.substring(0, sp), from, to) + phrase.substring(sp)
        }
        return phrase
    }

    private fun agreeWord(word: String, from: Double, to: Double, language: String): String {
        val lang = (language.ifBlank { I18n.code }).lowercase()
        if (lang.startsWith("fr")) return agree(word, from, to, language)
        if (lang.startsWith("en")) return agreeWordEn(word, from, to)
        return word
    }

    private fun agreeWordEn(word: String, from: Double, to: Double): String {
        if (word.isEmpty() || !word.all { it.isLetter() }) return word
        val l = word.lowercase()
        if (l in EN_INVARIABLE) return word
        val plural = when {
            from <= 1.0 && to > 1.0 -> true
            from > 1.0 && to <= 1.0 -> false
            else -> return word
        }
        return if (plural) {
            when {
                l.endsWith("s") || l.endsWith("x") || l.endsWith("z") || l.endsWith("ch") || l.endsWith("sh") ->
                    if (l.endsWith("s")) word else word + "es"
                l in EN_OES -> word + "es"
                l.endsWith("y") && l.length > 2 && l[l.length - 2] !in "aeiou" -> word.dropLast(1) + "ies"
                l == "leaf" -> word.dropLast(1) + "ves"
                l == "loaf" -> word.dropLast(1) + "ves"
                l == "half" -> word.dropLast(1) + "ves"
                else -> word + "s"
            }
        } else {
            when {
                l == "leaves" -> word.dropLast(3) + "f"
                l == "loaves" -> word.dropLast(3) + "f"
                l == "halves" -> word.dropLast(3) + "f"
                l.endsWith("ies") && l.length > 4 -> word.dropLast(3) + "y"
                l.endsWith("oes") && l.dropLast(2) in EN_OES -> word.dropLast(2)
                l.endsWith("ches") || l.endsWith("shes") || l.endsWith("xes") || l.endsWith("zes") -> word.dropLast(2)
                l.endsWith("s") && !l.endsWith("ss") && l.length > 2 -> word.dropLast(1)
                else -> word
            }
        }
    }

    private val THOUSANDS = Regex("\\d[ \\u00A0\\u202F]\\d{3}")
    private const val NUMBER = "\\d{1,3}(?:[ \\u00A0\\u202F]\\d{3})+|\\d+(?:[.,]\\d+)?"
    private const val FRAC = "\\d+\\s*[½¼¾⅓⅔]|\\d+\\s*/\\s*\\d+|[½¼¾⅓⅔]"
    private const val QTY_PAT = "$FRAC|$NUMBER"
    /** « 500 g », « 1,5 l », « 1 000 g », « ½ l » ; pas « 24 cm », « 2 gousses » ni « 3 l'oignon ». */
    private val AMOUNT = Regex(
        "(?<![\\p{L}\\d.,/½¼¾⅓⅔])($QTY_PAT)\\s?(kg|mg|ml|cl|dl|g|l)(?![\\p{L}'’])",
        RegexOption.IGNORE_CASE,
    )
    private const val CULINARY_MOD = "(?:(?:big|small|large|heaped|heaping|level|generous|rounded|scant|flat|grosse?s?|petite?s?|große?n?|kleine?n?|gehäufte?n?|gestrichene?n?)\\s+)?"
    private const val CULINARY_UNITS_PAT =
        "tablespoons?|teaspoons?|tbsps?|tsps?|fl\\.?\\s*oz\\.?|ounces?|oz\\.?|pounds?|lbs?\\.?|cups?|pinches?|dashes?|" +
            "cuillères?\\s+à\\s+(?:soupe|café)|c\\.\\s?à\\s?[sc]\\.|c\\.[sc]\\.|pincées?|" +
            "esslöffel|teelöffel|prisen?|" +
            "cucharaditas?|cucharadas?|pizcas?|culleradetes?|cullerades?|" +
            "cucchiaini?|cucchiaio|cucchiai|pizzichi?|pizzico|" +
            "łyżeczk[ai]|łyżeczek|łyżk[ai]|łyżek|szczypt[ay]?"
    private val CULINARY_UNIT_CI = Regex("^(?:$CULINARY_UNITS_PAT)$", RegexOption.IGNORE_CASE)
    private val CULINARY_CI = Regex(
        "(?<![\\p{L}\\d.,/½¼¾⅓⅔])($QTY_PAT)(\\s*$CULINARY_MOD)($CULINARY_UNITS_PAT)(?![\\p{L}'’])",
        RegexOption.IGNORE_CASE,
    )
    /** Abréviations allemandes sensibles à la casse (« EL », « TL ») pour ne jamais toucher à l'article espagnol « el ». */
    private val CULINARY_CS = Regex(
        "(?<![\\p{L}\\d.,/½¼¾⅓⅔])($QTY_PAT)(\\s+$CULINARY_MOD)(EL|TL)(?![\\p{L}'’])",
    )
    private val COUNT_CANDIDATE = Regex(
        "(?<![\\p{L}\\d.,/½¼¾⅓⅔])($QTY_PAT)(?![\\p{L}\\d.,/½¼¾⅓⅔])",
    )
    private const val POLISH_CHARS = "ąćęłńśźżĄĆĘŁŃŚŹŻ"
    private val NON_INGREDIENT_UNITS = setOf(
        "min", "mins", "minute", "minutes", "sec", "secs", "second", "seconds", "seconde", "secondes",
        "s", "h", "hr", "hrs", "hour", "hours", "heure", "heures", "std", "stunde", "stunden",
        "cm", "mm", "m", "in", "inch", "inches", "deg", "degree", "degrees", "c", "f", "fl",
        "cuillere", "cuilleres", "cuilleree", "cuillerees",
        "percent", "time", "times", "fois", "mal", "x", "speed", "vitesse", "stufe", "step", "etape",
        "portion", "portions", "serving", "servings", "person", "persons", "people", "pers", "personne", "personnes",
        "piece", "pieces", "morceau", "morceaux", "half", "halves", "quarter", "quarters", "part", "parts", "batch", "batches",
    )
    private val NON_INGREDIENT_PREFIX = setOf(
        "step", "etape", "speed", "vitesse", "stufe", "level", "niveau", "no", "n", "number", "numero",
        "setting", "mode", "program", "programme", "stage",
    )
    private val CLAUSE_BREAK = setOf(
        "and", "or", "then", "into", "onto", "with", "without", "for", "from", "until", "in", "on", "at", "to",
        "et", "ou", "puis", "dans", "sur", "avec", "sans", "pour", "jusqu", "und", "oder", "mit", "ohne", "y", "o", "con", "en",
    )
    private val PREP_STOP = setOf("of", "the", "a", "an", "more", "extra", "remaining", "other", "de", "du", "des", "la", "le", "les")
    private val PARTITIVE_PREP = setOf("of", "de", "des")
    private val COUNT_CONTAINERS = setOf(
        "clove", "can", "tin", "stalk", "stick", "slice", "sprig", "leaf", "sheet", "bunch", "pack", "packet", "sachet",
        "jar", "bottle", "head", "bulb", "strip", "fillet", "rasher", "pod", "knob", "handful", "scoop",
        "gousse", "tranche", "brin", "branche", "feuille", "boite", "pot", "paquet", "botte", "cube", "filet",
        "zehe", "scheibe", "zweig", "blatt", "dose", "packung", "bund", "diente", "lata", "rama", "hoja",
    )
    private val EN_INVARIABLE = setOf("tbsp", "tsp", "oz", "lb", "lbs", "fl", "fish", "rice", "garlic", "bread", "butter", "milk", "water", "sugar", "flour", "salt", "oil")
    private val EN_OES = setOf("tomato", "potato", "mango", "jalapeno")

    private fun separator(written: String, language: String): Boolean = when {
        written.contains(',') -> true
        written.contains('.') -> false
        else -> !(language.ifBlank { I18n.code }).lowercase().startsWith("en")
    }

    private fun decimal(v: Double, comma: Boolean): String {
        val r = Math.round(v * 100) / 100.0
        val s = if (r == floor(r)) r.toLong().toString() else r.toString()
        return if (comma) s.replace('.', ',') else s
    }

    private fun glyphs(v: Double, comma: Boolean): String {
        val whole = floor(v).toLong()
        val frac = v - whole
        if (frac < 1e-9) return whole.toString()
        val g = GLYPHS.firstOrNull { abs(it.first - frac) < 1e-6 }?.second ?: return decimal(v, comma)
        return if (whole == 0L) g else "$whole $g"
    }

    /**
     * Accord en nombre quand une quantité comptée passe le cap de 2 (en français, « 1,5 » reste au
     * singulier) : « 1 oignon » → « 2 oignons », « 2 gousses d'ail » → « 1 gousse d'ail ».
     * Seulement les mots du début, jusqu'au premier « de », « à », « en »… ou signe de ponctuation :
     * « 1 petit oignon rouge, émincé » → « 2 petits oignons rouges, émincé ». Français seulement.
     */
    fun agree(phrase: String, from: Double, to: Double, language: String = ""): String {
        if (!(language.ifBlank { I18n.code }).lowercase().startsWith("fr")) return phrase
        if (phrase.contains("(s)") || phrase.contains("(x)")) return phrase // « oignon(s) » : déjà neutre
        val plural = when {
            from < 2 && to >= 2 -> true
            from >= 2 && to < 2 -> false
            else -> return phrase
        }
        val cut = phrase.indexOfFirst { it in ",;:(" }.let { if (it < 0) phrase.length else it }
        var stop = false
        val head = phrase.substring(0, cut).split(' ').joinToString(" ") { w ->
            if (stop || w.isEmpty()) return@joinToString w
            if (w.lowercase() in STOP || w.any { it == '\'' || it == '’' || it == '.' || it.isDigit() }) {
                stop = true
                return@joinToString w
            }
            w.split('-').joinToString("-") { if (plural) pluralFr(it) else singularFr(it) }
        }
        return head + phrase.substring(cut)
    }

    /** Quantité comptée (pas un poids ni un volume) : l'accord s'applique. */
    fun isCount(unit: String): Boolean = METRIC[unit.trim().lowercase()] == null

    private val STOP = setOf("de", "du", "des", "à", "a", "au", "aux", "en", "pour", "ou", "et", "avec", "sans", "sur",
        "dans", "la", "le", "les", "un", "une", "par", "environ", "soit", "bien", "très")
    private val INVARIABLE = setOf("noix", "pois", "radis", "anchois", "ananas", "maïs", "riz", "jus", "os", "cassis",
        "brebis", "panais", "frais", "gros", "gras", "épais", "doux", "faux", "bio", "salsifis", "hachis", "couscous",
        "chinois", "tournedos", "lys")
    private val PLURAL_X = setOf("chou", "genou", "caillou", "bijou", "hibou", "joujou", "pou")

    private fun pluralFr(w: String): String {
        val l = w.lowercase()
        if (l.isEmpty() || !l.all { it.isLetter() } || l in INVARIABLE) return w
        return when {
            l.endsWith("s") || l.endsWith("x") || l.endsWith("z") -> w
            l in PLURAL_X || l.endsWith("au") || (l.endsWith("eu") && l != "bleu" && l != "pneu") -> w + "x"
            l.endsWith("al") -> w.dropLast(2) + "aux"
            else -> w + "s"
        }
    }

    private fun singularFr(w: String): String {
        val l = w.lowercase()
        if (l.isEmpty() || !l.all { it.isLetter() } || l in INVARIABLE) return w
        return when {
            l.endsWith("eux") -> w // crémeux, juteux : même forme au singulier
            l.endsWith("aux") && !l.endsWith("eaux") && !l.endsWith("yaux") -> w.dropLast(3) + "al"
            l.endsWith("aux") || l.endsWith("oux") -> w.dropLast(1)
            l.endsWith("s") && !l.endsWith("ss") && l.length > 2 -> w.dropLast(1)
            else -> w
        }
    }

    /** Poids estimé de tous les ingrédients pesés ou mesurés (ml comptés comme g), pesées hors liste comprises. */
    fun totalGrams(r: Recipe): Int {
        val listed = r.allIngredients.sumOf { i ->
            val q = QuantityLinks.parse(i.qty) ?: return@sumOf 0.0
            METRIC[i.unit.trim().lowercase()]?.let { q * it } ?: 0.0
        }
        // Pesées reliées d'après les quantités affichées, pas celles d'avant correction : une pesée corrigée
        // au-delà de la quantité d'origine compterait deux fois (et la fiche du téléphone, sans elles, différerait).
        val current = if (r.allIngredients.none { it.originalQty.isNotBlank() }) r
        else r.copy(ingredients = r.ingredients.map { g -> g.copy(items = g.items.map { it.copy(originalQty = "") }) })
        val unlisted = current.unlistedWeighings().sumOf { (si, _) -> r.steps.getOrNull(si)?.weigh?.grams ?: 0 }
        return (listed + unlisted).roundToLong().toInt()
    }
}

/**
 * La recette (déjà adaptée par l'utilisateur) pour [people] personnes. Les valeurs « de la recette »
 * (`originalQty`, `originalGrams`) suivent aussi, pour comparer à nombre de personnes égal.
 */
fun Recipe.forServings(people: Int): Recipe {
    if (servings <= 0 || people <= 0 || people == servings) return this
    val f = people.toDouble() / servings
    val groups = ingredients.map { g ->
        g.copy(items = g.items.map { i ->
            val q = Portions.scaleQty(i.qty, i.unit, f, language) ?: return@map i
            // « 1 oignon » → « 2 oignons » : sur l'unité si c'est un mot (« pincée »), sinon sur le nom.
            val from = QuantityLinks.parse(i.qty)
            val to = QuantityLinks.parse(q)
            val count = from != null && to != null && Portions.isCount(i.unit)
            val wordUnit = i.unit.isNotBlank() && i.unit.trim().all { it.isLetter() }
            i.copy(
                qty = q,
                originalQty = if (i.originalQty.isBlank()) "" else Portions.scaleQty(i.originalQty, i.unit, f, language) ?: i.originalQty,
                unit = if (count && wordUnit) Portions.agree(i.unit, from!!, to!!, language) else i.unit,
                name = Portions.scaleName(if (count && i.unit.isBlank()) Portions.agree(i.name, from!!, to!!, language) else i.name, f),
            )
        })
    }
    val origIngredients = allIngredients
    val newSteps = steps.map { s ->
        val w = s.weigh?.let { w ->
            val grams = Portions.roundGrams(w.grams * f)
            w.copy(
                grams = grams,
                label = Portions.scaleText(w.label, f, language, origIngredients),
                originalGrams = if (w.originalGrams > 0) Portions.roundGrams(w.originalGrams * f) else 0,
            )
        }
        s.copy(text = Portions.scaleText(s.text, f, language, origIngredients), weigh = w)
    }
    return copy(servings = people, ingredients = groups, steps = newSteps)
}
