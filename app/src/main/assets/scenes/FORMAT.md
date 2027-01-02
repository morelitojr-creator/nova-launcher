# NOVA scene format v1

One JSON file = one home widget, live (idle) wallpaper, or interactive wallpaper.
Drawn by NOVA's Canvas engine: no scripts, no images, tiny RAM. Max 64 KB, max 24 layers.

```json
{"nova":1,"type":"widget","name":"My clock","w":170,"h":84,"fps":15,"bg":"#00000000",
 "layers":[ {"t":"text","text":"{time}","x":0.5,"y":0.5,"size":0.5,"font":"thin"} ]}
```

Top level: `nova` (must be 1), `type` ("widget" | "wallpaper"), `name`, `interactive` (wallpaper only,
true = reacts to touch in immersive mode), `w`/`h` in dp (widget size, 60-360 x 40-240),
`fps` (1-30, keep low), `bg` (#RRGGBB or #AARRGGBB).

Coordinates are 0..1 of the view (x from left, y from top). Sizes are 0..1 fractions (text size and
rain/fish glyph size = fraction of height; r/w/h of shapes = fraction of the smaller side / width / height).
Any number can breathe: `{"v":0.5,"sin":[amplitude,hertz,phase]}`.
Colors: "#RRGGBB" or "#AARRGGBB". Text tokens: {time} {date} {hour} {minute} {battery}.

Layers (`t`):
- text: text, x, y, size, color, font (regular|thin|light|bold|mono), align (left|center|right), opacity
- rect: x, y (center), w, h, r (corner), color, opacity
- circle: x, y (center), r, color, opacity
- ring: x, y, r, width, color, track, bind ("battery") or value 0..1
- wave: y, amp, speed, freq, color, opacity  (filled wave to the bottom)
- rain: chars, count (columns), size, speed, trail, color   (falling glyph columns)
- particles: count, size, speed, color, touch (none|repel|attract)
- coral: count, size, color, accent   (branching coral on rocks along the floor)
- rays: count, speed, color   (soft light shafts from the surface)
- fish: count, length, size, speed, chars, color, touch (none|flee|attract|drag)   (school of glyph fish; drag = nearest fish follows finger)

Layers draw in order (first = back). Unknown layers are ignored. Keep counts small for a cheap scene.
