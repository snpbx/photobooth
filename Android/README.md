# SnapBox for Android

The booth on an Android tablet: the tablet's own camera, the camcorder look
from the Mac booth, and prints straight to a **Vozy U9** thermal label printer,
with no print service or driver in between.

Built for a **Redmi Pad SE** (1920 × 1200, 16:10, landscape). The screen is
laid out on a 1280 × 800 dp stage and scaled, so it also fits other landscape
tablets.

## What a guest does

1. **Tap to start.** The start screen is a mirror: the live camera fills it
   with no dark wash over it, so guests can see their faces clearly.
2. **Choose a format.** The 4×6 waybill comes as *Classic* (1 shot), *Grid*
   (4 shots) or *Strip* (3 shots). *Sticker Strip* is four 50×40 mm labels in
   a row, one shot on each, so they come off the roll like a photo strip.
   Every format is a layout the operator can edit, and Setup decides which are
   offered.
3. **Countdown and shots.** A framing guide marks what the print keeps and dims
   what it trims.
4. **Review.** The preview shows the sheet as the printer will print it: already
   dithered to black and white at 203 dpi. The guest picks the number of copies,
   then taps *Print*, *Retake* or *Finish*.
5. **Take your print.** The QR code on it, and the same code on screen, opens the
   guest's own page: the photographs in colour, the print in colour, and a
   save button for each. Then the booth goes back to the start screen.

Every session's colour copy is also saved to `Pictures/SnapBox` on the tablet.

## Designing layouts on the Mac — Layout Studio

**SnapBox Layout Studio** is a Mac app for designing the tablet's layouts on a
big screen. When they're done, it builds them into the APK.

```bash
Studio/build.sh                      # → dist/SnapBox Layout Studio.app
```

- **Library** on the left: every layout with a live thumbnail. Right-click a
  layout to offer or hide it, reorder, duplicate or delete it. New 4×6 or
  50×40 layouts are added from the bottom.
- **Canvas** in the middle: the label exactly as the head will print it
  (*Thermal print*), or as the guest's colour copy (*Colour copy*). Drag to
  move, pull the square to resize, and pull the circle to turn. Snapping and a
  grid are available, arrow keys nudge by 0.5 mm (5 mm with Shift), and Delete
  removes the selection. A sticker strip shows one label of the run at a time.
- **Inspector** on the right: the same controls as the tablet's editor, with
  placement typed in millimetres. *Tablet settings* holds what the APK sets up
  on the tablet: the title and footer, and the gallery, copied from the Mac
  booth's own settings.
- **Build APK** saves and builds `dist/SnapBox-Android.apk`. **Build & Install
  on Tablet** also installs it over USB debugging, keeping the tablet's
  sessions and its own settings.

The layouts live in `Android/app/src/main/assets/layouts/` (`templates.json`,
`booth.json` and the artwork in `branding/`), so they are versioned with the
code. When a new APK is installed, the tablet takes in the bundled layouts:
they replace their earlier copies and set the order, and layouts made on the
tablet alone are kept after them. A setting already changed on the tablet is
never overwritten by the bundle.

The Mac draws with Helvetica Neue and Menlo, and the tablet with Roboto and
Droid Sans Mono. Text fills its box on both, but letter shapes differ slightly.

From the command line, `LayoutStudio --save` writes the bundle and
`LayoutStudio --render <folder>` writes every layout as PNGs.

## Setup

**Long-press the top-right corner** (the faint ⚙) to open Setup. The back
button closes it.

| Section | What it holds |
|---|---|
| Event | Title and footer printed on the sheet, and the line on the start screen |
| Printer | USB / Bluetooth / Wi-Fi, TSPL or ESC/POS, darkness 0–15, photo brightness, dither |
| Alignment | For each paper: shift across and down in 0.5 mm steps, label gap, rotating 180°, the print head's width, a calibration label, and *Find the gap* |
| Layouts | The layout library: edit, offer or hide, reorder, duplicate, delete, start a new 4×6 or 50×40 |
| Digital copy | Cloudinary, GitHub Pages, the site's title, the Instagram account to follow, the notice about how long photos stay up, the upload queue |
| Guest code | Print the code, show it on screen, and whether it opens the guest's photos or a link of your own |
| Session | Front or back camera, countdown length, most copies a guest may ask for, printing without asking |

## Layout editor

Setup → *Layouts* → *Edit*. It works like the Mac booth's print layout editor.
The canvas is the printer's own render, so what you edit is what prints.

- **Add** photo slots, images or stickers (from the tablet's gallery), text,
  black bars, QR codes and a cutting line.
- **Drag** to move, pull the **square** to resize, and pull the **round handle**
  to turn. Everything snaps to the grid, to the label's middle, and to the edges
  and centres of everything else; turning snaps to 15°.
- **Exact placement:** across, down, width and height in millimetres, percent
  or printer dots, typed or nudged. Quarter turns, centring, duplicate, remove.
- **Photo slots:** which photograph each shows (two slots may share one), fill
  or fit, rounded corners, outline.
- **Images:** opacity, behind or in front of the photographs, inverted colours,
  *logo* dots (cut to black and white) or *photo* dots (dithered), and order.
- **Text:** `{TITLE}`, `{FOOTER}`, `{DATE}`, `{TIME}`, `{DAY}` and `{N}/{OF}`
  are filled in when the label prints. Sans or mono, bold, alignment, letter
  spacing, and white on black.
- **QR codes:** the panel says how many printer dots each square of a real
  session code will get, and warns when that is too small for a phone to read.
- **Label:** white or black background, a border, and *labels in a run*. With
  several labels in a run, each label takes the next photographs and the code
  goes on the last one (or on every one).

Layouts live in the app's own storage as `templates.json`, and the colour
copy of a session uses the same layout.

## Digital copy

The same Cloudinary account and the same site as the Mac booth, with the
tablet's sessions in folders of their own: `booth-tablet/<session>/` on
Cloudinary (the Mac uses `booth/`), and `t/<session>/` on the site (the Mac uses
`s/`). Each session uploads **the final print in colour, a GIF and a short
video**, and the guest page offers all three to view and save. The separate
photographs can be uploaded too (off by default, as on the Mac).

- **GIF:** every photograph in turn, each filling a page dressed in the layout's
  own branding, 480 px, looping, 0.4 s a frame.
- **Video:** 720×720 H.264. It shows the live view while the guests posed, a
  white flash at each shutter, each photograph held for 0.8 s, and the booth's
  card at the end.

The rest works as on the Mac booth. Each session gets an unguessable
address, `/s/<token>/`, fixed the moment it finishes. So the code is printed
before anything has uploaded, and it starts working once the queue drains,
which may be days later at a venue with no signal.

- **Cloudinary:** photographs and the colour print, through an **unsigned**
  upload preset. No API secret is kept on the tablet.
- **GitHub Pages:** the guest's page, in the Mac booth's Glyphy style, with the
  follow-us card, *Download all* and the notice. The tablet has no git, so it
  writes through GitHub's contents API with a **fine-grained token** limited to
  the one repository, with *Contents: read and write*. *Set up site* writes the
  landing page, `.nojekyll` and `robots.txt`.
- **Both together:** photographs on Cloudinary, the page on Pages, and the code
  opens the page.
- **Cloudinary alone:** the code opens the print.
- **Pages alone:** photographs go into the repository beside the page.

The queue is written to disk as each session ends. Every step (holding page,
each photograph, the print, the page) is remembered as it finishes, so a dropped
connection resumes instead of starting again. It retries every minute, or at
once with *Upload now*.

### Connecting the Vozy U9

- **USB.** Plug the printer into the tablet with a USB-C OTG adapter. Android
  asks once whether SnapBox may use it. Say yes and tick *always*. The booth
  switches itself to USB when the printer is plugged in.
- **Bluetooth.** Pair the printer once in Android's Bluetooth settings (Setup
  has a *Pair new…* button). Then pick it under *Paired printer*. The booth
  uses classic Bluetooth serial (SPP).
- **Wi-Fi.** Enter the printer's IP address. Port 9100 is the raw printing port
  most network label printers listen on.

### Aligning the paper

Each paper keeps its own position, because each roll sits differently under the
head. The 4×6 waybill nearly fills a 104 mm head. The 50×40 sticker roll is held
in the middle by the guides, so its picture has to start 27 mm in. That is where
the sticker starts out (*Centre on 104 mm head*).

1. Load the roll and press **Find the gap**. The printer measures the gap
   between labels itself (TSPL `GAPDETECT`) and feeds to the next label.
2. Print the **Calibration label**. It has a millimetre ruler on every edge.
3. Read what is missing. If the left ruler starts at 3, shift across by +3. If
   the right side is cut, use a negative shift. If the top is cut, shift down.
   If it comes out upside down, turn on *Rotate 180°*.
4. Print the calibration label again until all four rulers start at 0.

A shift moves the whole picture, and the label is declared wide enough to reach
it, so a printer that clips to the label size cannot cut it off.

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

## Testing without paper or accounts

`testing/fake_printer.py` is a TSPL printer on port 9100. It decodes every
label it receives to a PNG and lists the commands around it.
`testing/fake_web.py` stands in for Cloudinary's upload API and GitHub's
contents API on port 8800, and serves the site back for a browser. Each script
explains how to point the booth at it.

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
| `Booth.kt` | The camera, and a session from start to print and upload |
| `Template.kt` | The layout model, its JSON store, and the built-in layouts |
| `Layouts.kt` | Paper sizes and the renderer shared by print, screen and colour copy |
| `Editor.kt` | The layout library and the layout editor |
| `Qr.kt` | QR codes drawn on whole printer dots |
| `Gallery.kt` | Cloudinary, GitHub Pages, the guest page, and the upload queue |
| `Media.kt` | The GIF and the video |
| `Thermal.kt` | Dithering, packing to one bit, the TSPL and ESC/POS jobs |
| `Printers.kt` | USB bulk, Bluetooth SPP and port 9100 |
| `Vhs.kt` | The camcorder look: text, scanlines, corners |
| `Screens.kt` | Guest screens |
| `Setup.kt` | The operator console |
