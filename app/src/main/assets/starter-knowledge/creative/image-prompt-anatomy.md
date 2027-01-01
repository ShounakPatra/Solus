# Anatomy of an image prompt

A good prompt answers: what is in the image, how is it made, how does it feel. Put the most important element first; many models weigh early words more.

## Building blocks
1. **Subject:** who or what, with specifics ("an elderly fisherman mending a blue net").
2. **Action or pose:** what the subject is doing, and the expression.
3. **Setting:** place, time of day, weather, background elements.
4. **Style or medium:** photograph, watercolour, oil painting, pencil sketch, 3D render, flat vector illustration, pixel art, anime, linocut.
5. **Composition and camera:** close-up, wide shot, low angle, bird's-eye view, rule of thirds, centred, shallow depth of field, 35 mm lens.
6. **Lighting:** golden hour, soft window light, rim light, neon glow, overcast, candlelight, studio softbox.
7. **Colour and mood:** warm earth tones, muted pastel, high contrast, moody, serene, nostalgic.
8. **Quality or detail words:** highly detailed, sharp focus, film grain. Use them lightly; they matter less than clear content.

## Template
`[medium/style] of [subject] [action], in [setting], [lighting], [composition/camera], [colour/mood]`

Example: "Watercolour of an elderly fisherman mending a blue net on a wooden pier at dawn, soft golden light, wide shot, muted teal and amber palette, calm mood."

## Negative prompts
Models that support them accept a list of things to avoid: "blurry, extra fingers, text, watermark, low resolution". Say what you want in the main prompt before relying on negatives.

## Parameters
Common controls: aspect ratio (1:1, 3:2, 16:9, 9:16), seed (repeat a result), steps (more is slower, with diminishing returns), guidance or CFG scale (how closely to follow the prompt; moderate values like 5 to 8 are typical), and image-to-image strength (how far to move from the input).

## Tips
- Be concrete: "a red wool scarf" beats "a nice scarf".
- Avoid contradictions ("night, bright sunny day").
- Describe text sparingly; many models render words badly, so add text in an editor afterward.
- Iterate: change one element per attempt and keep the seed to compare.
- For consistent characters, reuse the same descriptive phrase and seed.
- Small local models do best with short prompts of 15 to 40 words.
- Respect people: avoid prompts that imitate private individuals or deceive.

## Quick review
Is the subject unmistakable? Is there one style, one lighting idea and one mood? Would a stranger imagine roughly the same picture from your words?
