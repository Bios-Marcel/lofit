# Exercise image seed

Use [`style-seed.png`](style-seed.png) as the first reference image for each
new exercise image. It fixes the athlete, clothes, palette, background, and
rendering style. An existing illustration or exercise photo can provide a
reference for the pose and equipment. The seed helps generations stay
visually consistent.

Use this prompt and fill in the four `{{...}}` fields. For gym machines, also
append the prompt below.

```text
Use case: stylized-concept
Asset type: Lofit exercise card illustration
Input image: strict reference for character identity, anatomy, outfit, palette,
background, lighting, linework, and rendering style.

Exercise: {{EXERCISE_NAME}}
Pose: {{ONE PRECISE SENTENCE DESCRIBING THE KEY POSITION}}
Equipment: {{EQUIPMENT OR "none"}}
View: {{FRONT, SIDE, REAR, OR THREE-QUARTER}}

Create one polished instructional illustration of the reference athlete doing
the exercise. Keep his face, hair, build, off-white T-shirt, deep green shorts,
and white socks. Match the seed's hairstyle with broad, matte chestnut-brown
shapes and faint shading at overlaps. Omit highlights, streaks, and individual
strands. Render the shirt and shorts with smooth color, broad shading, and only
the folds needed for the pose. Match the seed's plain, solid light warm gray
slip-ons with smooth uppers and flat soles in the same color. Omit laces,
eyelets, seams, stripes, logos, tread, and texture. Use the same near-black
charcoal card background and softly cel-shaded 2D finish as the reference. Show
the whole body and all equipment, centered with generous padding, on a wide 2:1
canvas. Choose a clear, anatomically correct key position.

No text, labels, logos, watermark, scenery, panel borders, motion trail,
cropped body parts, extra limbs, or extra equipment. Do not change the outfit,
character, colors, or art style.
```

## Gym machines

Use the [Narrow Stance Leg Press illustration](../../app/src/main/res/drawable-nodpi/exercise_db_205.webp)
as the machine style reference after the athlete seed. When regenerating an
illustration, also include the existing exercise image as the pose and
equipment reference.

```text
Match the leg press reference's simple machine rendering using this exercise's
own machine design. Use smooth matte gray steel tubes, dark pads, broad planes
of shading, and simple base rails that meet the floor directly. Leave clear
floor space wherever the athlete plants their feet. Keep the structural
supports, seat, pads, platforms, moving arms, and resistance
mechanism needed for the exercise. Show where the cable or lever connects and
keep any pivots visually simple. Include only the grips used in the pictured
pose and only the working plates or weight stack that load the movement.
Omit spare handles, side storage plates and pegs, visible screws and bolts,
adjustment markings, decals, and separate feet, leveling pads, and floor flanges.
Keep the machine stable and mechanically plausible.

For a regeneration, preserve the existing athlete's position, joint angles,
grip, and contact with the pads or footplate. Preserve the exercise phase,
camera angle, and framing. Use a flat dark blue-gray background (#1B1F24)
without texture or cast shadows so preparation can normalize it to app charcoal.
```

## Preparing images

Always process the original generated PNG with the prep script, for both new
images and regenerated replacements:

```sh
./scripts/prepare-exercise-image.sh generated.png exercise_lateral_raise
```

The script requires ImageMagick and Node.js. It normalizes to 627 x 314, estimates
the blue-grey background from the image border, replaces background pixels with
app charcoal (`#171A1A`), and removes tiny isolated background specks. It then
encodes WebP at quality 82 with compression method 6 and strips metadata. Pixels
outside the cleanup mask are preserved before WebP encoding. Use the original
PNG each time; reprocessing a WebP adds another lossy compression pass.

The result is written to `app/src/main/res/drawable-nodpi/<name>.webp`. A failed
conversion leaves an existing resource untouched.

Inspect every result at native size and zoomed in, especially dark plates,
cables, benches, walls, and the athlete's outline. Background cleanup is a
colour-based mask, so those details can need a manually corrected mask. For such
images, supply a black-and-white PNG aligned to the normalized 627 x 314 image:
white replaces a pixel with charcoal; black preserves its original colour.
This mask replaces automatic detection, allowing floor shadows to be cleared
while retaining a wall or equipment. Do not reuse a mask from a different pose
or generation. A background outside the supported dark blue-grey palette also
requires a mask.

```sh
./scripts/prepare-exercise-image.sh generated.png exercise_wall_sit background-mask.png
```

The mask must already be exactly 627 x 314 and contain only black and white;
the script does not resize it. WebP can introduce small colour variations near
edges; the background is exactly `#171A1A` before encoding.

Check the prep workflow with:

```sh
node --test scripts/tests/clean-exercise-background.test.mjs
```

## Female variants

Every bundled male exercise resource has a sibling `<name>_female` resource.
Some resource names share a retained WebP through
[`exercise_image_aliases.xml`](../../app/src/main/res/values/exercise_image_aliases.xml).
Male and female sharing decisions are independent. The original resource is
the male variant. `ExercisePictures.bundledResource` selects the
variant using the saved biological gender, for both resource IDs and image
names. User-uploaded pictures keep priority over bundled illustrations.

Use `style-seed.png` as the first reference, `style-seed-female.png` as the
female character reference, and the original exercise illustration as the
pose and equipment reference. Preserve the exercise, view, outfit, background,
and rendering style. Apply the same gym machine prompt when needed. The female
athlete has matte chestnut-brown hair tied behind her head. The ponytail stays
hidden in a straight-on front view. Match her off-white T-shirt, deep green
shorts, white socks, and plain gray slip-ons.
Keep only the folds needed for the pose.

`female-variants.json` records every source, destination, exercise name, and
full prompt from the built-in `image_gen` generation run. Normalize female
outputs with the same script, passing `<original_name>_female` as the name.

For an aliased image, follow its alias to find the current reference bitmap.
To regenerate only that resource, remove its alias entry before writing the
replacement WebP; leave the other variant's alias unchanged.

[`applied-deduplication.json`](applied-deduplication.json) records approved
sharing decisions and later regeneration overrides.
