// The hidden page scripts/site-logos.mjs draws logos in, with the app's own drawing code.
import { logoPng } from '../../src/renderer/logoPng';

(window as unknown as { renderLogo: (b64: string, mime: string) => Promise<string | null> }).renderLogo = (b64, mime) =>
  logoPng(Uint8Array.from(atob(b64), c => c.charCodeAt(0)), mime);
