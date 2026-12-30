# Axonory mark

The letter A with an impulse in place of the crossbar: a thought passing along an axon. Approved on 2026-12-26 after comparing four drawings. The discarded alternatives are preserved in Git history.

| File | Use |
| --- | --- |
| `axonory.svg` | The editable original: blue plate, white letter, warm dot |
| `axonory-mono.svg` | The mark in one colour, for themed icons and print |

## Colours

| Part | Value |
| --- | --- |
| Plate | `#2447C4`, the accent of the light theme |
| Letter | `#FFFFFF` |
| Impulse | `#FFB98A`. In the Android app it appears only on the blue of the plate, as the [impulse role](../design-system/README.md#colour) |

## Rules

- The grid is 108 units, as in an Android adaptive icon. Launchers show the middle 72 and always keep a circle of 66. The mark stays inside that circle.
- Draw the letter and the dot together and keep their proportions. No shadow, gradient, outline or text.
- On a photo or a coloured background use the full icon with its plate. Without the plate use the one-colour mark.
- The first launch on Android shows the full icon with its plate above the title. Do not use the mark, the letter with its dot, for a status or a button inside the apps. The dot alone on its blue is the impulse and has the meanings listed for that role.

## Platform resources

| Platform | Files | How they are made |
| --- | --- | --- |
| Android | `androidApp/src/main/res/drawable/icon.xml`, `icon_mono.xml`, `values/colors.xml`, `mipmap-anydpi/ic_launcher.xml` | The same path data as in the SVG. The launcher cuts the plate and tints the one-colour layer |
| macOS | `macosApp/icon/Axonory.icns` | `macosApp/icon/draw.sh` draws the sizes from 64 to 1024 pixels on the macOS plate of 824 in 1024. macOS makes 16 and 32 itself: it puts images of its own size there into a grey frame |

After a change to `axonory.svg`, copy the path into the two drawables and into `draw.sh`, then run `macosApp/icon/draw.sh`.

## Checks

Android 16 launcher, plain and themed in both looks, and the macOS icon at 128, 64, 32 and 16 next to the apps of the system.

![](checks/android-launcher.png)
![](checks/android-themed.png)
![](checks/macos-icon.png)
