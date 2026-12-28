# Rooting the Monsieur Cuisine Smart SKMS 1200 C1 (Allwinner R818, Android 10)

> **Warning — read first:** This procedure requires opening the cooker to reach the mainboard,
> unlocking the bootloader (which factory-resets Android userdata), and flashing a Magisk-patched
> `boot.img`. Keep a verified backup of your stock partitions before writing anything, never accept
> Lidl OTA updates after rooting, and proceed at your own risk.

This guide documents a complete, repeatable, non-destructive root path verified end-to-end on
**SilverCrest Monsieur Cuisine Smart SKMS 1200 C1** units (`QUAD-CORE R818 SW0801K` / `peony`,
Android 10 `CVTE_V2.6.5_20230613_SW0801K` and `CVTE_V2.7.6_20230613_SW0801K`, base firmware `3090`,
`SELinux Enforcing`) running **Toque** natively.

`/system` and `/vendor` are never modified — all C1 Android 10 compatibility fixes live in a small
Magisk overlay module, and the stock app remains intact and reversible.

**Credits:** This path builds directly on the Allwinner A133/R818 FEL U-Boot & `fastboot-usb.py`
work by [GlassworksHQ/glassworks](https://github.com/GlassworksHQ/glassworks), the C1 unlock and
boot-patching scripts by [M0P (`c1-root-files`)](https://github.com/M0P/camybrith-cooking/tree/c1-root-files/docs/c1-root),
the C1 hardware / `forceboot` / `awbms_config` / `librx_serial_port_jni.so` discoveries shared
in [Tidusneo/camybrith-cooking#1](https://github.com/Tidusneo/camybrith-cooking/issues/1) by
`topes1`, `M0P`, `jonasniesner`, and `HagiaHaya`, and the `V2.7.6` / Linux host / Magisk v31.1
field notes reported in [#59](https://github.com/Wuki60/MrCuisineVibeConnect/issues/59) by
`sebastianipe`.

---

## 0. Confirm you actually have a C1 (Allwinner R818)

Do **not** use the MediaTek / SP Flash Tool guide (`mtkclient`) on a C1.

1. On the cooker, open **Settings → About → About this device**.
2. Long-press **"About Monsieur Cuisine"** (~2 seconds) until a service password prompt appears.
3. The password is `<LAST4>_Mc30` where `<LAST4>` is the last 4 characters of your serial number
   (uppercase, e.g. if your serial ends in `ABCD`, the password is `ABCD_Mc30`).
   - **No on-screen keyboard appears on that prompt:** plug a plain USB keyboard into one of the
     hidden USB-A ports under the security-Torx cover on the back of the display housing (or use an
     already-paired keyboard) and type the password + Enter.
4. Once inside the hidden Android / factory info screens, check:
   - **Board:** `QUAD-CORE R818` (`SW0801K`)
   - **Android Version:** `10`
5. **Do this BEFORE opening the cooker:** open Android **Settings → About** → tap **Build number**
   7 times to unlock **Developer options**, then go to **Developer options** and turn **ON**:
   - **OEM unlocking** *(required — without this, `oem unlock` returns `FAIL ability is 0`!)*
   - **USB debugging**
   - Connect the cooker to your Wi-Fi network so you can reach it over Wi-Fi ADB later.

---

## 1. Tools & files to prepare on your computer

You need a Linux or macOS machine (or Linux VM/USB passthrough) with:

- **Tools:** `adb`, `fastboot`, Python 3 + `pyusb` (`pip install pyusb`), `libusb-1.0`, `unzip`,
  and [`sunxi-fel`](https://github.com/linux-sunxi/sunxi-tools) built from source.
- **Glassworks Allwinner A133/R818 FEL U-Boot & fastboot client:**
  - [`u-boot-sunxi-with-spl.bin`](https://github.com/GlassworksHQ/glassworks/releases/download/installer-files-2/u-boot-sunxi-with-spl.bin)
  - [`u-boot.bin`](https://github.com/GlassworksHQ/glassworks/releases/download/installer-files-2/u-boot.bin)
  - [`fastboot-usb.py`](https://github.com/GlassworksHQ/glassworks/blob/8c556f13b09c7ca79f82c24c714866f266accae9/frames/aqara-s1-plus/tools/fel/fastboot-usb.py)
- **M0P's C1 unlock & offline boot-patch scripts** from
  [`M0P/camybrith-cooking` (`c1-root-files` branch)](https://github.com/M0P/camybrith-cooking/tree/c1-root-files/docs/c1-root):
  - `unlock/stock-oem-unlock.py`
  - `boot/patch-boot.sh` and `boot/overlay/*`
- **Magisk v31.1 APK** from [topjohnwu/Magisk](https://github.com/topjohnwu/Magisk/releases/tag/v31.1)
  (we extract the `armeabi-v7a` payload + host `magiskboot` offline).
- **USB cable:** a **plain USB-A male to USB-A male** data cable (or a direct USB-A port on an
  older laptop without USB-C PD negotiation).
  - **Important hardware/cable warning:** USB-C-to-A adapters and USB-C PD ports frequently cause
    unstable enumeration, overcurrent trips, or disconnects on the C1's USB-A OTG port. If `1f3a:efe8`
    keeps dropping or refuses to connect, swap to a direct USB-A host port and a short, solid cable.

---

## 2. Entering persistent FEL mode (`1f3a:efe8`)

> **Why FEL drops after ~2 seconds if you only plug in USB:**
> On the C1, simply plugging in USB without pulling `forceboot` low lets the Allwinner BootROM
> briefly appear (or fall straight through to eMMC) and drop off USB after ~2 seconds. You **must**
> short `forceboot` to `GND` at power-on to hold the SoC in persistent FEL mode.

1. **Unplug the cooker from mains power** and remove the bowl.
2. Open the display/tablet housing to expose the R818 mainboard (PCB photo showing the `forceboot`
   and `GND` test pads is linked in
   [issue #59](https://github.com/Wuki60/MrCuisineVibeConnect/issues/59#issuecomment-7671067192) and
   [camybrith-cooking#1](https://github.com/Tidusneo/camybrith-cooking/issues/1)).
3. Connect your USB data cable to the **OTG-capable USB-A port** on the C1 (only one of the two
   USB-A ports is wired for FEL/fastboot — if one stays silent, switch to the other).
4. Hold fine metal tweezers across **`forceboot` and `GND`** on the PCB.
5. While holding the short, **power on** the board (via the USB port or main power — note: the screen
   stays completely black in FEL mode; that is normal).
6. Keep holding for ~2 seconds, then check on your computer:
   ```bash
   sunxi-fel ver
   ```
   You should see:
   ```text
   AWUSBFEX soc=00001855(A133/R818) ...
   ```
7. Once `sunxi-fel ver` succeeds, **release the tweezers**. The SoC stays in persistent FEL mode
   until reset or power-cycled.

---

## 3. Boot Glassworks U-Boot into RAM (read-only)

Do **not** use `sunxi-fel uboot u-boot-sunxi-with-spl.bin` directly — the SPL leaves the CPU at
408 MHz, so a single large FEL upload hits `sunxi-fel`'s 10 s timeout. Instead, load the SPL first,
upload `u-boot.bin` to `0x4a000000` in **64 KiB chunks**, and jump to it:

```bash
# 1. Initialize DRAM via SPL
sunxi-fel spl u-boot-sunxi-with-spl.bin

# 2. Upload u-boot.bin to 0x4a000000 in 64 KiB chunks
python3 - <<'PY'
import subprocess, tempfile, pathlib
data = pathlib.Path("u-boot.bin").read_bytes()
base = 0x4a000000
step = 65536
for off in range(0, len(data), step):
    with tempfile.NamedTemporaryFile() as f:
        f.write(data[off:off+step]); f.flush()
        subprocess.run(["sunxi-fel", "write", hex(base + off), f.name], check=True)
PY

# 3. Boot U-Boot (starts fastboot gadget on USB)
sunxi-fel reset64 0x4a000000
```

Within ~2 seconds, the cooker re-enumerates as a standard Android fastboot device (`fastboot devices`
lists it). Nothing on eMMC has been touched yet.

> **Linux / AMD xHCI USB-C port gotcha:** Full-speed FEL (`12 Mbps`) can work on a direct laptop
> port while high-speed Glassworks fastboot (`480 Mbps`) fails with
> `device descriptor read/64, error -71`. Routing the cable through a plain **USB 2.0 hub** (or
> dock) resolves it. If a full 32 MiB `fastboot flash boot` later stalls mid-transfer over a hub,
> flash the image in **2 MiB slices** via `pyusb` (`download:00200000` + `oem run:mmc write`) and
> verify with a SHA-256 readback.

---

## 4. Take a full verified backup of stock partitions

Glassworks' U-Boot includes `oem run:` and `get_staged` upload support. Dump **at minimum**
`boot`, `misc`, `vbmeta`, `vbmeta_system`, `vbmeta_vendor`, `recovery`, `dtbo`, `env`, `frp`,
`bootloader`, `private`, and the first 1 MiB of eMMC (`mmc_head_1m.bin`), and **read `boot`,
`misc`, and `vbmeta` twice** to verify bit-for-bit identical SHA-256 hashes:

```bash
mkdir -p backup-c1
fastboot oem run:"mmc dev 1"

# Dump GPT/boot0 header (first 1 MiB)
fastboot oem run:"mmc read 0x50000000 0 0x800"
fastboot oem run:"setexpr fastboot_upload_size 0x800 * 200"
fastboot get_staged backup-c1/mmc_head_1m.bin

# Helper to dump any named GPT partition
dump_part() {
  local name="$1" out="$2"
  fastboot oem run:"part start mmc 1 $name s"
  fastboot oem run:"part size mmc 1 $name n"
  fastboot oem run:"mmc read 0x50000000 \$s \$n"
  fastboot oem run:"setexpr fastboot_upload_size \$n * 200"
  fastboot get_staged "$out"
}

for p in boot misc vbmeta vbmeta_system vbmeta_vendor recovery dtbo env frp bootloader private; do
  dump_part "$p" "backup-c1/${p}.img"
done

# Double-read check critical partitions
for p in boot misc vbmeta; do
  dump_part "$p" "backup-c1/${p}.check.img"
  cmp "backup-c1/${p}.img" "backup-c1/${p}.check.img" && rm "backup-c1/${p}.check.img"
done

sha256sum backup-c1/*.img backup-c1/mmc_head_1m.bin > backup-c1/SHA256SUMS
```

Verify `head -c 8 backup-c1/boot.img` prints `ANDROID!`. Copy `backup-c1/` to a second drive before
continuing.

---

## 5. Unlock the bootloader (`oem unlock`)

The C1's stock U-Boot fastboot (`1f3a:1010`) only accepts `oem unlock` when entered from stock
Android Recovery, and **the standard `fastboot` CLI hangs on it** (due to USB data-toggle /
`SET_CONFIGURATION` quirks). Use `M0P`'s `stock-oem-unlock.py` (which drives Glassworks'
`fastboot-usb.py`) instead.

1. While still in Glassworks U-Boot fastboot, copy your backed-up `misc.img`, write a
   `boot-recovery` BCB into its first 1,088 bytes (`bootloader_message`), flash it to `misc`, and
   reboot into **stock Android Recovery**:
   ```bash
   cp backup-c1/misc.img misc-recovery.img
   python3 - <<'PY'
   with open("misc-recovery.img", "r+b") as f:
       f.seek(0)
       f.write(b"boot-recovery" + b"\x00" * (1088 - len(b"boot-recovery")))
   PY
   fastboot flash misc misc-recovery.img
   fastboot reboot
   ```
2. The cooker boots into **Android Recovery**.
   - **Gotcha:** the physical front dial does **not** navigate Android Recovery! Use the
     **touchscreen** directly: tap **"Reboot to bootloader"** and confirm it.
3. **Before tapping confirm**, arm `stock-oem-unlock.py` on your computer so it catches `1f3a:1010`
   the instant stock fastboot appears (on macOS, prefix with `DYLD_LIBRARY_PATH=/opt/homebrew/lib`):
   ```bash
   FASTBOOT_USB=/path/to/fastboot-usb.py python3 stock-oem-unlock.py unlock
   ```
   When it catches `1f3a:1010`, you should see:
   ```text
   oem unlock: OKAYUnlock device successfully!
   ```
   *(If you instead see `FAIL ability is 0`, you skipped Step 0's **OEM unlocking** toggle in Android
   Developer options — reboot to Android, restore `misc.img` if needed, enable OEM unlocking, and
   retry. On Linux, if `stock-oem-unlock.py` hits `Errno 5` during its initial `getvar` probes,
   skip the pre-unlock `getvar` calls and send `set_configuration(1)` → `oem unlock` directly with
   64-byte status reads.)*
4. Unlocking wipes userdata. Re-enter FEL + Glassworks U-Boot (Steps 2–3) and **restore your stock
   `misc.img`** so the unit boots normally:
   ```bash
   fastboot flash misc backup-c1/misc.img
   ```

---

## 6. Patch `boot.img` offline with Magisk 31.1 + persistent Wi-Fi ADB

On the C1, Android switches the external USB-A ports to **Host mode** once Android boots, which
means **USB ADB is unavailable in normal Android**. You must bake your computer's ADB public key
(`~/.android/adbkey.pub`) and TCP ADB port `5555` bring-up into `boot.img`'s Magisk `overlay.d`
**before** flashing.

Key C1-specific requirements (verified on Android 10 `SELinux Enforcing`):

1. **32-bit userspace (`armeabi-v7a`):** even though the R818 is a 64-bit SoC, the C1's Android 10
   userspace is 32-bit — extract Magisk's `lib/armeabi-v7a/` binaries (`libmagiskinit.so`,
   `libmagisk.so`, `libinit-ld.so`, `libbusybox.so`), while using your host architecture's
   `magiskboot` (`x86_64` on Intel Linux, or `arm64-v8a` on Apple Silicon/ARM64 Linux).
2. **Leave `PREINITDEVICE` empty (`PREINITDEVICE=""`):** the C1 has no `cache` partition (Android 10
   dynamic partitions) and `/data` is unencrypted, so leaving `PREINITDEVICE` unset lets `magiskinit`
   skip the pre-init mount cleanly. Keep `KEEPVERITY=true` and `KEEPFORCEENCRYPT=true`.
3. **SELinux label on `overlay.d/toque.rc`:** stock user builds enforce SELinux (`init` cannot
   transition to `u:r:su:s0`), so the boot service **must** use `seclabel u:r:magisk:s0`:

   ```rc
   # overlay.d/toque.rc
   on post-fs-data
       mkdir /data/adb/magisk 0755 root root
       copy ${MAGISKTMP}/magisk-busybox /data/adb/magisk/busybox
       chmod 0755 /data/adb/magisk/busybox
       mkdir /data/misc/adb 02750 system shell
       copy ${MAGISKTMP}/toque_adb_keys /data/misc/adb/adb_keys
       chown system shell /data/misc/adb/adb_keys
       chmod 0640 /data/misc/adb/adb_keys

   service toque_adb /system/bin/sh ${MAGISKTMP}/toque_adb.sh
       user root
       group root system
       seclabel u:r:magisk:s0
       oneshot
       disabled

   on property:sys.boot_completed=1
       start toque_adb
       setprop service.adb.tcp.port 5555
       stop adbd
       start adbd
   ```
   Where `overlay.d/sbin/toque_adb.sh` appends `overlay.d/sbin/toque_adb_keys` (your
   `~/.android/adbkey.pub`) to `/data/misc/adb/adb_keys` (`chown system:shell`, `chmod 0640`,
   `restorecon`) and grants Magisk `su` policy to `adb shell` (UID `2000`):
   ```sh
   # Note: adbkey.pub normally has no trailing newline; keep `|| [ -n "$k" ]` or POSIX `read`
   # skips the key and Wi-Fi ADB comes up `unauthorized`.
   while IFS= read -r k || [ -n "$k" ]; do
       [ -n "$k" ] || continue
       grep -qxF "$k" "$ADB_KEYS" 2>/dev/null || echo "$k" >> "$ADB_KEYS"
   done < "$KEYS"
   ```
   ```sh
   magisk --sqlite "REPLACE INTO policies (uid,policy,until,logging,notification) VALUES(2000,2,0,1,0)"
   ```

Run `M0P`'s `patch-boot.sh` (adjusted for the `seclabel u:r:magisk:s0`, `PREINITDEVICE=""`, and the
`read -r k || [ -n "$k" ]` fix above):

```bash
MAGISK_APK=/path/to/Magisk-v31.1.apk ./patch-boot.sh backup-c1/boot.img backup-c1/toque-boot.img
```

Flash the patched boot image from Glassworks U-Boot fastboot, then reboot:

```bash
fastboot flash boot backup-c1/toque-boot.img
fastboot reboot
```

Reassemble the cooker, plug it into mains power, and complete the brief post-wipe Wi-Fi setup.

> **Important OTA warning (`V2.7.6` and newer):** As soon as Wi-Fi connects during first-boot
> setup on `V2.7.6`, the cooker can start downloading and installing a Lidl OTA **automatically
> with no option to decline**. Before connecting the cooker to Wi-Fi, **block internet access for
> the cooker in your router** (keeping local LAN/WLAN open so Wi-Fi ADB works) until you complete
> Step 7.1 (`pm disable-user --user 0 com.discovery.systemupdate`).

Note the cooker's IP from your router or Android Wi-Fi settings, and connect:

```bash
adb connect <COOKER_IP>:5555
adb shell su -c id
# Expect: uid=0(root) gid=0(root) context=u:r:magisk:s0
```

You should never need to open the case again.

---

## 7. Post-root hardening & the C1 Magisk compatibility module

Run these once over Wi-Fi ADB (`adb shell`):

### 7.1 Disable Lidl OTA updater (prevents OTAs from overwriting Magisk `boot`)
```bash
adb shell su -c "pm disable-user --user 0 com.discovery.systemupdate"
```

### 7.2 Add a persistent Wi-Fi ADB safeguard (`/data/adb/service.d/99-adb-wifi.sh`)
Toque recognises the R818 board by itself and never turns off Wi-Fi ADB on a C1; on every other robot it is
turned off at each start. This script brings it back should Android drop it:

```bash
adb shell su -c 'mkdir -p /data/adb/service.d && cat > /data/adb/service.d/99-adb-wifi.sh << "EOF"
#!/system/bin/sh
setprop service.adb.tcp.port 5555
setprop ctl.restart adbd 2>/dev/null || true
EOF
chmod 0755 /data/adb/service.d/99-adb-wifi.sh'
```

### 7.3 Optional: self-healing Wi-Fi watchdog (`/data/adb/service.d/98-wifi-watchdog.sh`)
The C1's `aicwf_sdio` (AIC8800) Wi-Fi driver can occasionally stall in 802.11 association without
reconnecting on its own. This lightweight Magisk `service.d` watchdog respects intentional Wi-Fi
off (`wifi_on=0`) and cycles `svc wifi` only after two consecutive failed default-gateway checks:

```bash
adb shell su -c 'mkdir -p /data/adb/service.d && cat > /data/adb/service.d/98-wifi-watchdog.sh << "EOF"
#!/system/bin/sh
PIDFILE=/data/local/tmp/wifi-watchdog.pid
LOGFILE=/data/local/tmp/wifi-watchdog.log

if [ -f "$PIDFILE" ]; then
    OLD=$(cat "$PIDFILE" 2>/dev/null)
    [ -n "$OLD" ] && [ -d "/proc/$OLD" ] && exit 0
fi

(
    echo $$ > "$PIDFILE"
    sleep 20
    settings put global wifi_sleep_policy 2 2>/dev/null || true
    dumpsys deviceidle whitelist +app.toque >/dev/null 2>&1 || true

    FAILS=0
    BACKOFF=45

    log() {
        echo "$(date "+%Y-%m-%d %H:%M:%S") $1" >> "$LOGFILE"
        tail -n 100 "$LOGFILE" > "$LOGFILE.tmp" 2>/dev/null && mv "$LOGFILE.tmp" "$LOGFILE"
    }

    log "watchdog started (pid=$$)"
    while true; do
        sleep "$BACKOFF"
        W_ON=$(settings get global wifi_on 2>/dev/null | tr -d "\r\n ")
        if [ "$W_ON" = "0" ]; then
            FAILS=0; BACKOFF=45; continue
        fi

        GW=$(ip route 2>/dev/null | awk "/^default/ {print \$3; exit}")
        HAS_IP=$(ip -4 addr show wlan0 2>/dev/null | grep -c "inet ")

        if [ "$HAS_IP" -ge 1 ] && [ -n "$GW" ] && ping -c 1 -W 3 "$GW" >/dev/null 2>&1; then
            [ "$FAILS" -gt 0 ] && log "recovered (gw=$GW)"
            FAILS=0; BACKOFF=45
        else
            FAILS=$((FAILS + 1))
            if [ "$FAILS" -ge 2 ]; then
                log "wifi stalled (has_ip=$HAS_IP gw=$GW fails=$FAILS) -> bouncing svc wifi"
                svc wifi disable >/dev/null 2>&1
                sleep 3
                svc wifi enable >/dev/null 2>&1
                sleep 20
                [ "$BACKOFF" -lt 240 ] && BACKOFF=$((BACKOFF + 45))
            fi
        fi
    done
) </dev/null >/dev/null 2>&1 &
EOF
chmod 0755 /data/adb/service.d/98-wifi-watchdog.sh'
```

### 7.4 Ensure Magisk v31.1 environment is complete (`/data/adb/magisk/`)
With an offline-patched boot image (without launching the Magisk app once), `magiskd` on Magisk
v31.1 may log `Magisk environment incomplete, abort` and skip mounting modules if `/data/adb/magisk/`
only contains `busybox`. Populate `/data/adb/magisk/` from your `Magisk-v31.1.apk` before rebooting:

```bash
TMP=$(mktemp -d)
unzip -oq Magisk-v31.1.apk 'assets/*' 'lib/armeabi-v7a/*' -d "$TMP"
adb shell su -c "mkdir -p /data/adb/magisk"
adb push "$TMP/assets/." /data/local/tmp/magisk_env/
for f in "$TMP"/lib/armeabi-v7a/lib*.so; do
  name=$(basename "$f"); name=${name#lib}; name=${name%.so}
  adb push "$f" "/data/local/tmp/magisk_env/$name"
done
adb shell su -c 'cp -r /data/local/tmp/magisk_env/. /data/adb/magisk/ && chmod 0755 /data/adb/magisk/magisk* /data/adb/magisk/busybox /data/adb/magisk/boot_patch.sh 2>/dev/null; rm -rf /data/local/tmp/magisk_env'
rm -rf "$TMP"
```

### 7.5 Create the non-destructive `toque_c1_compat` Magisk module
Two Allwinner / CVTE Android 10 quirks must be overlayed via Magisk (without touching `/system` or
`/vendor`):

1. **`/vendor/etc/awbms_config`:** Allwinner's `BackgroundManagerService` has `skipService: true`
   and kills `app.toque:machine` unless `app.toque` is listed under `whitelist:`.
2. **`/system/lib/librx_serial_port_jni.so`:** CVTE's system service calls
   `Java_com_cvte_rx_systemservice_SerialPort_serialConfigVminVtime` every ~5 seconds and resets
   `/dev/ttyS2` from `min=1 time=0` to `min=128 time=1`, stalling serial reads. Neutralizing that
   function to return `0` (`movs r0, #0; bx lr` — 4 bytes: `00 20 70 47`) keeps `/dev/ttyS2` at
   `min=1 time=0`.

Pull both stock files from your cooker, verify and patch them locally, then push them into
`/data/adb/modules/toque_c1_compat/`:

```bash
# 1. Pull stock files from the cooker
adb pull /vendor/etc/awbms_config stock_awbms_config
adb pull /system/lib/librx_serial_port_jni.so stock_librx_serial_port_jni.so

# 2. Add app.toque directly under whitelist: in awbms_config (plain one-entry-per-line format)
python3 - <<'PY'
import re
raw = open("stock_awbms_config", "rb").read()
nl = b"\r\n" if b"whitelist:\r\n" in raw else b"\n"
assert b"whitelist:" + nl in raw, "unexpected awbms_config format"
if not re.search(rb"(?m)^app\.toque\r?$", raw):
    raw = raw.replace(b"whitelist:" + nl, b"whitelist:" + nl + b"app.toque" + nl, 1)
open("patched_awbms_config", "wb").write(raw)
PY

# 3. Verify prologue & patch serialConfigVminVtime at 0x1014 (verified on both V2.6.5 and V2.7.6)
#    IMPORTANT: verify the symbol offset with `readelf -s` / `objdump` if your firmware differs!
python3 - <<'PY'
b = bytearray(open("stock_librx_serial_port_jni.so", "rb").read())
expected = bytes.fromhex("2de9f047")  # push {r4-r10, lr}
assert b[0x1014:0x1018] == expected, f"Unexpected bytes at 0x1014: {b[0x1014:0x1018].hex()} — check offset with objdump!"
b[0x1014:0x1018] = bytes.fromhex("00207047")  # movs r0, #0; bx lr
open("patched_librx_serial_port_jni.so", "wb").write(b)
print("Patched librx_serial_port_jni.so OK")
PY

# 4. Install as a Magisk module
adb push patched_awbms_config /data/local/tmp/awbms_config
adb push patched_librx_serial_port_jni.so /data/local/tmp/librx_serial_port_jni.so
adb shell su -c '
M=/data/adb/modules/toque_c1_compat
mkdir -p "$M/system/vendor/etc" "$M/system/lib"
cat > "$M/module.prop" << "EOF"
id=toque_c1_compat
name=Toque Smart C1 Compatibility
version=1.0
versionCode=1
author=Toque C1
description=Whitelists app.toque in awbms_config and neutralizes 5s ttyS2 termios reset in librx_serial_port_jni.so
EOF
cp /data/local/tmp/awbms_config "$M/system/vendor/etc/awbms_config"
cp /data/local/tmp/librx_serial_port_jni.so "$M/system/lib/librx_serial_port_jni.so"
chmod 0644 "$M/module.prop" "$M/system/vendor/etc/awbms_config" "$M/system/lib/librx_serial_port_jni.so"
rm -f /data/local/tmp/awbms_config /data/local/tmp/librx_serial_port_jni.so
'
adb reboot
```

After reboot, reconnect over Wi-Fi ADB and verify both overlays are mounted:

```bash
adb connect <COOKER_IP>:5555
adb shell grep app.toque /vendor/etc/awbms_config
adb shell "su -c 'dd if=/system/lib/librx_serial_port_jni.so bs=1 skip=4116 count=4 2>/dev/null | od -An -tx1'"
# Expect: 00 20 70 47
```

---

## 8. Install Toque & grant root

1. Install the **Smart** APK (`Toque-smart-x.y.z.apk`, built with `-PtoqueSmart=true`):
   ```bash
   adb install -r Toque-smart-x.y.z.apk
   ```
2. Grant Magisk root to `app.toque` (Magisk v31 does not always pop up an interactive prompt on
   headless/kiosk screens — pre-grant by UID):
   ```bash
   UID_TOQUE=$(adb shell "stat -c %u /data/data/app.toque" | tr -d '\r')
   adb shell su -c "magisk --sqlite \"REPLACE INTO policies (uid,policy,until,logging,notification) VALUES($UID_TOQUE,2,0,1,0)\""
   ```
3. Launch Toque, open **Settings → Advanced → Real machine**:
   - Confirm auto-detection reports **Monsieur Cuisine Smart C1 (R818)** (`/dev/ttyS2`).
   - Tap **Apply** (Toque disables `SerialPortMC30Service` cleanly, opens `/dev/ttyS2` at
     `9600 8N1 raw`, and arms to **Ready** in ~1 second).
   - Verify with bowl empty first (hand near the power switch): scale reading, lid open/close, bowl
     seated/removed, short low-speed manual spin, and a small amount of water heating.
   - Finally, test a **full cold power-cycle** (power switch off → wait 10 s → power on) and verify
     Wi-Fi ADB, Toque auto-launch, and `/dev/ttyS2` arming all come back cleanly.

---

## Returning to the stock Lidl app

- **Soft switch (keeps root):** Toque → **Settings → Advanced → Return to stock app** (re-enables
  `SerialPortMC30Service` and disables Toque's boot launch).
- **Full stock restore:** Enter FEL + Glassworks U-Boot (Steps 2–3) and run
  `fastboot flash boot backup-c1/boot.img` (and re-enable `com.discovery.systemupdate` if desired).
