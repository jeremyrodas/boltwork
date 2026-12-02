/**
 * Turns a website's icon (any format a browser decodes) into the 64 px PNG that's saved on an item. Used by the app
 * (siteIcon.ts) and by scripts/site-logos.mjs, which makes the logos that ship with Boltwork the same way.
 */
const SIZE = 64;

/** The icon as a PNG data URL, or null if it isn't an image or is too small or blank to be a logo. */
export async function logoPng(bytes: Uint8Array, mime: string): Promise<string | null> {
  const src = URL.createObjectURL(new Blob([bytes as Uint8Array<ArrayBuffer>], { type: mime }));
  try {
    // An <img> decodes every format sites use (ICO, PNG, SVG, WebP…), and runs no script in an SVG.
    const img = new Image();
    img.src = src;
    await img.decode();
    const w = img.naturalWidth || SIZE, h = img.naturalHeight || SIZE;
    if (w < 8 || h < 8) return null;
    const canvas = document.createElement('canvas');
    canvas.width = canvas.height = SIZE;
    const ctx = canvas.getContext('2d')!;
    ctx.imageSmoothingQuality = 'high';
    const draw = (box: number) => {
      const scale = box / Math.max(w, h);
      ctx.drawImage(img, (SIZE - w * scale) / 2, (SIZE - h * scale) / 2, w * scale, h * scale);
    };
    draw(SIZE);
    const px = ctx.getImageData(0, 0, SIZE, SIZE).data;
    let opaque = 0, light = 0, weight = 0;
    for (let i = 0; i < px.length; i += 4) {
      const a = px[i + 3];
      if (a > 16) opaque++;
      light += a * (0.2126 * px[i] + 0.7152 * px[i + 1] + 0.0722 * px[i + 2]) / 255;
      weight += a;
    }
    // A blank image (fully transparent) is no logo.
    if (!opaque) return null;
    // A logo with see-through parts (GitHub's black cat) could vanish on a dark theme, so it goes on a tile, inset a
    // little, the way logos sit on app icons: white, or dark for a logo that's nearly all white (PlayStation's).
    // Logos that fill their square keep their own background.
    if (opaque < SIZE * SIZE * 0.9) {
      ctx.clearRect(0, 0, SIZE, SIZE);
      ctx.fillStyle = light / weight > 0.85 ? '#1f2330' : '#fff';
      ctx.fillRect(0, 0, SIZE, SIZE);
      draw(SIZE * 0.72);
    }
    return canvas.toDataURL('image/png');
  } catch { return null; } finally { URL.revokeObjectURL(src); }
}
