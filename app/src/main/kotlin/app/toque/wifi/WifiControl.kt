package app.toque.wifi

import android.os.Handler
import android.os.Looper
import app.toque.Logbook
import app.toque.companion.LanAddress
import app.toque.core.i18n.tr
import app.toque.core.machine.RootShell
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Contrôle du Wi-Fi par root (`svc wifi enable/disable`) et lecture de l'état de la connexion
 * (SSID, IP, signal RSSI, fréquence, vitesse). Utile sur le Smart C1 (puce AIC8800 SDIO) pour
 * couper, rallumer ou relancer le Wi-Fi directement depuis l'interface sans redémarrer le robot.
 */
object WifiControl {
    class Failure(message: String) : Exception(message)

    data class Status(
        val enabled: Boolean,
        val connected: Boolean = false,
        val ssid: String = "",
        val ip: String = "",
        val rssi: Int = 0,
        val freqMhz: Int = 0,
        val linkMbps: Int = 0,
        val root: Boolean = false,
    )

    @Volatile var last: Status? = null
        private set

    @Volatile var shell: (String, Long) -> RootShell.Result = { cmd, ms -> RootShell.run(cmd, ms) }

    private const val REPORT =
        "echo \"U=\$(id -u)\"; " +
        "echo \"W=\$(settings get global wifi_on 2>/dev/null)\"; " +
        "echo \"I=\$(ip -4 addr show wlan0 2>/dev/null | grep -oE 'inet [0-9.]+' | head -n1 | cut -d' ' -f2)\"; " +
        "echo \"D=\$(dumpsys wifi 2>/dev/null | grep -m1 'mWifiInfo')\""

    fun query(): Status = remember(parseStatus(shell(REPORT, 8_000).out))

    fun setEnabled(enable: Boolean, log: Logbook? = null): Status {
        val cmd = if (enable) "enable" else "disable"
        val script =
            "[ \"\$(id -u)\" = 0 ] || { echo \"U=\$(id -u)\"; exit 0; }\n" +
            "svc wifi $cmd\n" +
            (if (enable) "n=0; while [ \$n -lt 12 ]; do ip -4 addr show wlan0 2>/dev/null | grep -q 'inet ' && break; sleep 1; n=\$((n+1)); done\n"
            else "sleep 2\n") +
            REPORT
        val r = shell(script, 20_000)
        val s = remember(parseStatus(r.out))
        if (!s.root) {
            log?.write("wifi", "Wi-Fi : pas de root")
            throw Failure(tr("Cette action demande l'accès root (Magisk)."))
        }
        log?.write("wifi", if (enable) "Wi-Fi activé (${s.ip.ifEmpty { "en connexion" }})" else "Wi-Fi coupé")
        return s
    }

    fun reconnect(log: Logbook? = null): Status {
        val script =
            "[ \"\$(id -u)\" = 0 ] || { echo \"U=\$(id -u)\"; exit 0; }\n" +
            "svc wifi disable\n" +
            "sleep 2\n" +
            "svc wifi enable\n" +
            "n=0; while [ \$n -lt 15 ]; do ip -4 addr show wlan0 2>/dev/null | grep -q 'inet ' && break; sleep 1; n=\$((n+1)); done\n" +
            REPORT
        val r = shell(script, 25_000)
        val s = remember(parseStatus(r.out))
        if (!s.root) {
            log?.write("wifi", "Reconnexion Wi-Fi : pas de root")
            throw Failure(tr("Cette action demande l'accès root (Magisk)."))
        }
        log?.write("wifi", "Wi-Fi relancé (${s.ip.ifEmpty { "en connexion" }})")
        return s
    }

    private fun remember(s: Status): Status {
        last = s
        return s
    }

    internal fun parseStatus(out: String): Status {
        var uid = -1
        var wifiOn = ""
        var ip = ""
        var info = ""
        for (line in out.lineSequence()) {
            when {
                line.startsWith("U=") -> uid = line.substring(2).trim().toIntOrNull() ?: -1
                line.startsWith("W=") -> wifiOn = line.substring(2).trim()
                line.startsWith("I=") -> ip = line.substring(2).trim()
                line.startsWith("D=") -> info = line.substring(2).trim()
            }
        }
        if (ip.isEmpty()) ip = LanAddress.ipv4().orEmpty()
        val enabled = wifiOn != "0"
        val ssidRaw = Regex("""SSID:\s*([^,]+)""").find(info)?.groupValues?.get(1)?.trim().orEmpty().trim('"')
        val ssid = if (ssidRaw.equals("<unknown ssid>", ignoreCase = true)) "" else ssidRaw
        val rssi = Regex("""RSSI:\s*(-?\d+)""").find(info)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val freq = Regex("""Frequency:\s*(\d+)""").find(info)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val speed = Regex("""Link speed:\s*(-?\d+)""").find(info)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val connected = enabled && ip.isNotEmpty()
        return Status(
            enabled = enabled,
            connected = connected,
            ssid = ssid,
            ip = ip,
            rssi = rssi,
            freqMhz = freq,
            linkMbps = if (speed > 0) speed else 0,
            root = uid == 0,
        )
    }
}

object WifiJob {
    enum class Action { NONE, ENABLE, DISABLE, RECONNECT }

    private val exec: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "toque-wifi") }
    private val main = Handler(Looper.getMainLooper())

    @Volatile var status: WifiControl.Status? = null
        private set
    @Volatile var checking = false
        private set
    @Volatile var action = Action.NONE
        private set
    @Volatile var failed = false
        private set
    @Volatile var message = ""
        private set
    @Volatile var onChange: (() -> Unit)? = null

    val busy: Boolean get() = action != Action.NONE

    fun refresh() {
        if (busy || checking) return
        checking = true
        notifyUi()
        exec.execute {
            val s = try { WifiControl.query() } catch (_: Exception) { WifiControl.Status(enabled = LanAddress.ipv4() != null, connected = LanAddress.ipv4() != null, ip = LanAddress.ipv4().orEmpty()) }
            main.post {
                status = s
                checking = false
                notifyUi()
            }
        }
    }

    fun set(enable: Boolean, log: Logbook? = null) {
        if (busy) return
        action = if (enable) Action.ENABLE else Action.DISABLE
        failed = false
        message = ""
        notifyUi()
        exec.execute {
            var s: WifiControl.Status? = null
            var err = ""
            try {
                s = WifiControl.setEnabled(enable, log)
            } catch (e: WifiControl.Failure) {
                err = e.message.orEmpty()
            } catch (e: Exception) {
                err = e.message ?: tr("Erreur Wi-Fi")
            }
            main.post {
                if (s != null) status = s
                action = Action.NONE
                failed = err.isNotEmpty()
                message = err
                notifyUi()
            }
        }
    }

    fun reconnect(log: Logbook? = null) {
        if (busy) return
        action = Action.RECONNECT
        failed = false
        message = ""
        notifyUi()
        exec.execute {
            var s: WifiControl.Status? = null
            var err = ""
            try {
                s = WifiControl.reconnect(log)
            } catch (e: WifiControl.Failure) {
                err = e.message.orEmpty()
            } catch (e: Exception) {
                err = e.message ?: tr("Erreur Wi-Fi")
            }
            main.post {
                if (s != null) status = s
                action = Action.NONE
                failed = err.isNotEmpty()
                message = err
                notifyUi()
            }
        }
    }

    private fun notifyUi() = main.post { onChange?.invoke() }
}
