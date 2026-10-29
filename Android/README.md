# SnapBox for Android

The booth on an Android tablet: the tablet's own camera, the camcorder look
from the Mac booth, and prints straight to a **Vozy U9** thermal label printer,
with no print service or driver in between.

Built for a **Redmi Pad SE** (1920 × 1200, 16:10, landscape). The screen is
laid out on a 1280 × 800 dp stage and scaled, so it also fits other landscape
tablets.

## What a guest does

1. **Tap to start.**
2. **Choose a format.** The 4×6 waybill comes as *Classic* (1 shot), *Grid*
   (4 shots) or *Strip* (3 shots). The 50×40 mm sticker takes 1 shot.
   Setup decides which formats are offered.
3. **Countdown and shots.** A framing guide marks what the print keeps and dims
   what it trims.
4. **Review.** The preview shows the sheet as the printer will print it: already
   dithered to black and white at 203 dpi. The guest picks the number of copies,
   then taps *Print*, *Retake* or *Finish*.
5. **Take your print**, and the booth goes back to the start screen.

Every sheet is also saved to `Pictures/SnapBox` on the tablet.

## Setup

**Long-press the top-right corner** (the faint ⚙) to open Setup. The back
button closes it.

| Section | What it holds |
|---|---|
| Event | Title and footer printed on the sheet, and the line on the start screen |
| Printer | USB / Bluetooth / Wi-Fi, TSPL or ESC/POS, darkness 0–15, photo brightness, dither, label gap, shifting the print right or down, rotating it 180°, and a test print for each paper size |
| Session | Formats offered, front or back camera, countdown length, most copies a guest may ask for, printing without asking |

### Connecting the Vozy U9

- **USB.** Plug the printer into the tablet with a USB-C OTG adapter. Android
  asks once whether SnapBox may use it. Say yes and tick *always*. The booth
  switches itself to USB when the printer is plugged in.
- **Bluetooth.** Pair the printer once in Android's Bluetooth settings (Setup
  has a *Pair new…* button). Then pick it under *Paired printer*. The booth
  uses classic Bluetooth serial (SPP).
- **Wi-Fi.** Enter the printer's IP address. Port 9100 is the raw printing port
  most network label printers listen on.

Always start with a **test print** for the paper that is loaded. If the print
is offset or the label gap is wrong, adjust *Label gap*, *Shift right* or
*Shift down*. If it comes out upside down, turn on *Rotate 180°*.

### Language

The Vozy U9, like most 4″ shipping-label printers, takes **TSPL**, and that is
the default. If the test print comes out blank or prints rows of characters,
switch to **ESC/POS**.

## Paper

| Paper | Size | Dots at 203 dpi |
|---|---|---|
| 4×6 waybill | 100 × 150 mm | 800 × 1200 |
| Sticker | 50 × 40 mm | 400 × 320 |

Photographs are converted to grey, stretched, lightened to allow for thermal
dot gain, lightly sharpened, then dithered (Atkinson by default,
Floyd–Steinberg as an option). Text and rules are drawn after the dither and
snapped to pure black, so they print sharp.

## Build

Needs JDK 17 and the Android SDK (platform 34). On this Mac both come from
Homebrew:

```bash
brew install openjdk@17
brew install --cask android-commandlinetools
```

```bash
cd Android
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
./gradlew assembleRelease
```

The APK is written to `app/build/outputs/apk/release/app-release.apk` and copied
to `dist/SnapBox-Android.apk`. It is signed with the debug key, which is fine
for installing on your own tablet but not for the Play Store.

## Install on the tablet

On the Redmi Pad SE, allow installing apps from unknown sources for whatever
app opens the APK (Files, Drive, Telegram…). Then open `SnapBox-Android.apk`.
Or, with USB debugging turned on:

```bash
adb install -r dist/SnapBox-Android.apk
```

For an event, turn on **screen pinning** (Settings → Security → App pinning) so
guests can't leave the booth.

## Source

| File | |
|---|---|
| `MainActivity.kt` | Full screen, keep screen on, permissions, printer plugged in over USB |
| `Booth.kt` | The camera, and a session from start to print |
| `Layouts.kt` | Paper sizes, the four formats, and drawing the sheet |
| `Thermal.kt` | Dithering, packing to one bit, the TSPL and ESC/POS jobs |
| `Printers.kt` | USB bulk, Bluetooth SPP and port 9100 |
| `Vhs.kt` | The camcorder look: text, scanlines, corners |
| `Screens.kt` | Guest screens |
| `Setup.kt` | The operator console |
