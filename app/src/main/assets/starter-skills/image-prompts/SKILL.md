---
name: image-prompts
description: Write and improve text-to-image prompts for generate_image or other image models. Use when the user describes a picture they want or asks for better image prompts.
version: 1.0
---
# Image prompts

1. Write prompts in English. Order: subject, setting, style or medium, lighting, composition, extra detail.
2. Be concrete: "a red fox in fresh snow at dawn, soft rim light, 35mm photo" beats "a nice fox picture".
3. Keep it under about 60 words. Put exclusions in a short "avoid:" line only if the model supports negative prompts.
4. Give 2 or 3 variations that differ in style. If generate_image is available and the user agrees, call it with the one they pick.
