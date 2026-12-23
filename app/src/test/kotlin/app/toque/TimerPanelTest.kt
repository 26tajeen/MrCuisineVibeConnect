package app.toque

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView
import app.toque.core.recipes.Ingredient
import app.toque.core.recipes.IngredientGroup
import app.toque.core.recipes.Recipe
import app.toque.core.recipes.RecipeSource
import app.toque.core.recipes.Step
import app.toque.core.time.KitchenTimerList
import app.toque.machine.MachineService
import app.toque.ui.MainActivity
import app.toque.ui.TimerPanel
import app.toque.ui.Timers
import app.toque.ui.Ui
import app.toque.ui.screens.CookScreen
import app.toque.ui.screens.RecipeScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/**
 * La fenêtre des minuteurs : savoir à quoi sert chacun, et d'où il est parti.
 *
 * Le nom d'un minuteur est facultatif et se tape au clavier : à la création (champ « Nom (facultatif) » de
 * la fenêtre « Nouveau minuteur »), ou plus tard en touchant le nom d'un minuteur en cours. La saisie se
 * fait dans une carte en haut de l'écran, que le clavier ne couvre pas ; sans nom, le minuteur s'appelle
 * « Minuteur », comme avant. La liste des minuteurs en cours montre, sous le temps restant, la durée
 * demandée.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-rFR-w1024dp-h600dp-land-mdpi", application = ScreenshotApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TimerPanelTest {
    private val outDir = File(System.getProperty("toque.screenshots") ?: "build/screenshots").apply { mkdirs() }
    private lateinit var activity: MainActivity
    private var activityController: ActivityController<MainActivity>? = null
    private var serviceController: ServiceController<MachineService>? = null

    /** Hauteurs du clavier d'Android 6 mesurées sur deux robots (1024 × 600) : SKMC 1100 A1 et SKMC 1200. */
    private val keyboards = listOf(277, 322)
    private val screenH = 600

    /** Une étape à la main avec une durée : l'écran de cuisson propose son minuteur. */
    private val pain = Recipe(
        id = "perso-pain-minuteur", title = "Pain du soir", servings = 4, source = RecipeSource.USER,
        ingredients = listOf(IngredientGroup(items = listOf(Ingredient("500", "g", "farine")))),
        steps = listOf(Step("Laisser lever la pâte 30 min sous un linge."), Step("Façonner le pain.")),
    )

    @After fun tearDown() {
        try {
            activityController?.pause()?.stop()?.destroy()
        } catch (_: Throwable) {
        }
        try {
            serviceController?.destroy()
        } catch (_: Throwable) {
        }
        idle(2)
    }

    private val decor get() = activity.window.decorView
    private val timers get() = Timers.of(activity)

    private fun idle(rounds: Int = 1) {
        repeat(rounds) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun start() {
        val app = RuntimeEnvironment.getApplication() as ScreenshotApp
        val service = Robolectric.buildService(MachineService::class.java).create().also { serviceController = it }.get()
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, MachineService::class.java),
            service.onBind(Intent(app, MachineService::class.java)))
        activity = Robolectric.buildActivity(MainActivity::class.java).setup().also { activityController = it }.get()
        val end = System.currentTimeMillis() + 10_000
        while (!app.machine.snapshot.ready) {
            assertTrue("base simulée pas prête", System.currentTimeMillis() < end)
            idle()
        }
        layout()
    }

    /** Une mise en page comme Android la fait : mesure, placement, puis l'annonce aux écouteurs de la fenêtre. */
    private fun layout() {
        idle(2)
        repeat(3) {
            decor.measure(View.MeasureSpec.makeMeasureSpec(1024, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(screenH, View.MeasureSpec.EXACTLY))
            decor.layout(0, 0, 1024, screenH)
            decor.viewTreeObserver.dispatchOnGlobalLayout()
            idle()
        }
    }

    /** Le clavier sort ([px] > 0) ou rentre (0), comme Android le dit à la fenêtre : par une mise en page. */
    private fun keyboard(px: Int) {
        activity.visibleBottom = { screenH - px }
        layout()
    }

    private fun shot(name: String) {
        layout()
        val bmp = Bitmap.createBitmap(1024, screenH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        decor.draw(canvas)
        // Le clavier, que les essais n'ont pas : la zone qu'il couvre.
        val k = activity.keyboardHeight
        if (k > 0) {
            canvas.drawRect(0f, (screenH - k).toFloat(), 1024f, screenH.toFloat(), Paint().apply { color = 0xFF2A2F3A.toInt() })
            canvas.drawText("(clavier, $k px)", 440f, screenH - k / 2f, Paint().apply { color = 0xFF9AA4B2.toInt(); textSize = 26f; isAntiAlias = true })
        }
        File(outDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun <T : View> all(v: View, type: Class<T>, out: ArrayList<T> = ArrayList()): List<T> {
        if (type.isInstance(v)) out += type.cast(v)!!
        if (v is ViewGroup) for (i in 0 until v.childCount) all(v.getChildAt(i), type, out)
        return out
    }

    /** Les textes [text] qui se voient. */
    private fun texts(text: String): List<TextView> = all(decor, TextView::class.java).filter { it.isShown && it.text.toString() == text }

    /** Le bouton (ou la ligne qui se touche) qui porte le texte [text]. */
    private fun button(text: String): View {
        var v: View = texts(text).lastOrNull() ?: throw AssertionError("texte absent : $text")
        while (!v.isClickable) v = v.parent as View
        return v
    }

    /** Ce qui se touche et s'annonce [description] (le champ du nom, le nom d'un minuteur de la liste). */
    private fun described(description: String): View =
        all(decor, View::class.java).single { it.isShown && it.isClickable && it !is EditText && it.contentDescription == description }

    private fun press(v: View) {
        assertTrue("ne se voit pas", v.isShown)
        v.performClick()
        layout()
    }

    /** Le champ de la carte de saisie. */
    private fun field(): EditText = all(decor, EditText::class.java).single { it.isShown }

    private fun noField() = assertTrue("la carte de saisie est restée", all(decor, EditText::class.java).none { it.isShown })

    private val shownKeyboard get() = shadowOf(activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).isSoftInputVisible

    /** Haut et bas de [v] à l'écran. */
    private fun span(v: View): IntRange {
        val xy = IntArray(2)
        v.getLocationOnScreen(xy)
        return xy[1]..(xy[1] + v.height)
    }

    /** Tape [name] dans la carte ouverte et valide par la touche du clavier ; le clavier se referme. */
    private fun typeAndValidate(name: String) {
        field().setText(name)
        field().onEditorAction(EditorInfo.IME_ACTION_DONE)
        keyboard(0)
        noField()
    }

    /** À la création : le champ ouvre la carte de saisie, le nom revient dans la fenêtre, la durée choisie est gardée. */
    @Test fun aNewTimerIsNamedOnTheKeyboard() {
        start()
        TimerPanel.open(activity)
        layout()
        assertEquals("sans nom, le champ dit qu'il est facultatif", 1, texts("Nom (facultatif)").size)
        press(button("10 min"))
        shot("minuteurs-1-nouveau")

        press(described("Nom du minuteur"))
        assertTrue("la carte n'a pas ouvert le clavier", shownKeyboard)
        assertEquals("le champ s'ouvre vide", "", field().text.toString())
        assertEquals("vide, il montre le nom par défaut", "Minuteur", field().hint.toString())
        // La carte, son champ et ses boutons restent au-dessus du clavier.
        for (kb in keyboards) {
            keyboard(kb)
            val limit = screenH - kb
            assertTrue("champ à ${span(field())}, clavier à $limit", span(field()).first >= 0 && span(field()).last <= limit)
            for (b in listOf("Annuler", "OK")) assertTrue("« $b » à ${span(button(b))}, clavier à $limit", span(button(b)).last <= limit)
        }
        field().setText("Pâtes al dente")
        field().setSelection(field().text.length)
        shot("minuteurs-2-nom-saisie")
        typeAndValidate("  Pâtes \n al dente ")

        // Retour à la fenêtre du minuteur : le nom, nettoyé, et la durée choisie avant.
        assertEquals(1, texts("Pâtes al dente").size)
        assertTrue(texts("Nom (facultatif)").isEmpty())
        assertEquals(1, texts("10:00").size)
        shot("minuteurs-3-nouveau-nomme")
        // Le champ se rouvre sur le nom, pour le corriger ; « Annuler » n'y change rien.
        press(described("Nom du minuteur"))
        assertEquals("Pâtes al dente", field().text.toString())
        field().setText("Autre chose")
        press(button("Annuler"))
        keyboard(0)
        noField()
        assertEquals(1, texts("Pâtes al dente").size)

        press(button("Démarrer"))
        val t = timers.running.single()
        assertEquals("Pâtes al dente", t.label)
        assertEquals(10 * 60_000L, t.durationMs)
        assertEquals("lancé à la main : aucune étape", "", t.key)
    }

    /** Un nom effacé, ou jamais donné : « Minuteur », comme avant. Un nom trop long est coupé. */
    @Test fun withoutANameATimerIsCalledMinuteur() {
        start()
        // Le nom est facultatif : sans toucher au champ, « Démarrer » lance le minuteur comme avant, sans clavier.
        TimerPanel.open(activity)
        layout()
        press(button("Démarrer"))
        assertFalse("le clavier s'est ouvert sans qu'on touche au champ", shownKeyboard)
        assertEquals(listOf("Minuteur"), timers.running.map { it.label })
        assertEquals(TimerPanel.DEFAULT_SECONDS * 1000L, timers.running.single().durationMs)
        timers.cancel(timers.running.single().id)

        TimerPanel.open(activity)
        layout()
        press(described("Nom du minuteur"))
        typeAndValidate("Riz")
        press(described("Nom du minuteur"))
        typeAndValidate("   ")
        assertEquals("le nom effacé, le champ redevient facultatif", 1, texts("Nom (facultatif)").size)
        press(button("Démarrer"))
        assertEquals(listOf("Minuteur"), timers.running.map { it.label })

        // Le champ n'accepte pas plus de caractères que le nom n'en garde.
        TimerPanel.open(activity)
        layout()
        press(button("Nouveau minuteur"))
        press(described("Nom du minuteur"))
        field().setText("x".repeat(KitchenTimerList.MAX_LABEL + 20))
        assertEquals(KitchenTimerList.MAX_LABEL, field().text.length)
        typeAndValidate("Sauce tomate")
        press(button("Démarrer"))
        assertEquals(setOf("Minuteur", "Sauce tomate"), timers.running.map { it.label }.toSet())
    }

    /** Dans la liste des minuteurs en cours, le nom se touche pour en changer ; le compte à rebours continue. */
    @Test fun aRunningTimerIsRenamedFromTheList() {
        start()
        val plain = timers.start("Minuteur", 5 * 60_000L)!!
        val oven = timers.start("Four", 40 * 60_000L)!!
        TimerPanel.open(activity)
        layout()
        shot("minuteurs-4-liste")

        // « Minuteur » n'est pas un nom : le champ s'ouvre vide.
        press(described("Renommer Minuteur"))
        assertTrue("la carte n'a pas ouvert le clavier", shownKeyboard)
        assertEquals("", field().text.toString())
        keyboard(keyboards.last())
        field().setText("Œufs mollets")
        field().setSelection(field().text.length)
        shot("minuteurs-5-renommer")
        press(button("OK"))
        keyboard(0)
        noField()
        // La liste revient avec le nouveau nom ; ni la fin ni la durée n'ont bougé.
        assertEquals(1, texts("Œufs mollets").size)
        assertEquals(1, texts("Minuteurs").size)
        assertEquals(plain.copy(label = "Œufs mollets"), timers.running.first { it.id == plain.id })
        shot("minuteurs-6-liste-renomme")

        // « Annuler » : rien ne change.
        press(described("Renommer Four"))
        assertEquals("Four", field().text.toString())
        field().setText("Gratin")
        press(button("Annuler"))
        keyboard(0)
        noField()
        assertEquals(oven, timers.running.first { it.id == oven.id })
        assertEquals(1, texts("Four").size)

        // Un nom vidé rend « Minuteur ».
        press(described("Renommer Œufs mollets"))
        typeAndValidate("")
        assertEquals("Minuteur", timers.running.first { it.id == plain.id }.label)
        assertNotNull(described("Renommer Minuteur"))

        // Le nom est enregistré : il revient quand l'interface est relancée.
        press(described("Renommer Four"))
        typeAndValidate("Gratin")
        activity.closeOverlay()
        assertEquals(setOf("Minuteur", "Gratin"), Timers.reload(activity).running.map { it.label }.toSet())
    }

    /** Sous le temps restant, la durée demandée : elle ne suit pas le compte à rebours, et « +1 min » l'allonge. */
    @Test fun theListShowsTheDurationAskedFor() {
        start()
        val rice = timers.start("Riz", 10 * 60_000L)!!
        val stew = timers.start("Minuteur", 90 * 60_000L)!!
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(150))
        TimerPanel.open(activity)
        layout()
        fun remaining(id: Long) = Ui.clock(timers.running.first { it.id == id }.remaining(timers.now()))
        assertTrue("le compte à rebours n'a pas avancé : ${remaining(rice.id)}", remaining(rice.id) < "09:00")
        // La durée demandée est juste sous le temps restant de son minuteur (la barre du haut montre aussi
        // le temps restant du premier : on lit celui de la ligne).
        fun timeAbove(asked: TextView) = (asked.parent as ViewGroup).getChildAt(0) as TextView
        val asked = texts("sur 10 min").single()
        val time = timeAbove(asked)
        assertEquals(remaining(rice.id), time.text.toString())
        assertTrue("durée demandée à ${span(asked)}, temps restant à ${span(time)}", span(asked).first >= span(time).last - 8 && span(asked).first <= span(time).last + 8)
        assertEquals(remaining(stew.id), timeAbove(texts("sur 1 h 30").single()).text.toString())
        shot("minuteurs-7-duree-demandee")

        // « +1 min » sur le premier (celui qui finit le plus tôt) : une minute de plus à faire, et au total.
        val before = timers.running.first { it.id == rice.id }
        var plus: View = texts("+1 min").first()
        while (!plus.isClickable) plus = plus.parent as View
        press(plus)
        val after = timers.running.first { it.id == rice.id }
        assertEquals(before.endsAt + 60_000L, after.endsAt)
        assertEquals(11 * 60_000L, after.durationMs)
        assertEquals("sur 11 min", asked.text.toString())
        assertTrue(texts("sur 10 min").isEmpty())
        assertEquals(remaining(rice.id), time.text.toString())
        // L'autre minuteur n'a pas bougé.
        assertEquals(1, texts("sur 1 h 30").size)
        assertEquals(stew, timers.running.first { it.id == stew.id })
    }

    /** Le minuteur lancé par une étape de recette reste celui de l'étape une fois renommé : elle n'en propose pas un second. */
    @Test fun theTimerOfARecipeStepKeepsItsStepWhenRenamed() {
        start()
        val app = activity.app
        app.recipes.saveUser(pain)
        val end = System.currentTimeMillis() + 10_000
        while (app.recipes.index.entries.none { it.id == pain.id }) {
            assertTrue("recette pas enregistrée", System.currentTimeMillis() < end)
            idle()
        }
        activity.push(RecipeScreen(activity, app.recipes.get(pain.id)!!))
        idle()
        activity.push(CookScreen(activity, app.recipes.getAdjusted(pain.id)!!, 0))
        layout()

        press(button("Minuteur 30 min"))
        val mine = timers.running.single()
        assertEquals("Étape 1 · Pain du soir", mine.label)
        assertEquals("Étape 1 · Pain du soir", mine.key)
        assertTrue("l'étape montre son minuteur qui tourne", texts("Minuteur 30 min").isEmpty())
        val running = all(decor, TextView::class.java).single { it.isShown && it.text.startsWith("Minuteur · ") }

        // Renommé depuis la liste des minuteurs.
        press(running.parent as View)
        press(described("Renommer Étape 1 · Pain du soir"))
        assertEquals("Étape 1 · Pain du soir", field().text.toString())
        typeAndValidate("Pâte à pain")
        activity.closeOverlay()
        layout()
        val renamed = timers.running.single()
        assertEquals(mine.copy(label = "Pâte à pain"), renamed)

        // L'étape ne propose pas un second minuteur : le sien tourne toujours.
        assertTrue("l'étape propose de nouveau son minuteur", texts("Minuteur 30 min").isEmpty())
        assertTrue(running.isShown)
        assertFalse(timers.running.isEmpty())
        assertNull(timers.running.firstOrNull { it.label == "Étape 1 · Pain du soir" })
    }
}
