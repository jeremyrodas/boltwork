// Electron side of scripts/site-logos.mjs: fetches each candidate site's logo and has the hidden page draw it.
import { app, BrowserWindow } from 'electron';
import { readFileSync, writeFileSync } from 'node:fs';
import { fetchSiteIcon } from '../../src/main/siteIcon';

const [listFile, outFile, pageFile, limitArg, mergeArg] = process.argv.slice(-5);
const merge = mergeArg === 'merge';
const limit = Number(limitArg);
const CONCURRENCY = 6;
// At most this many sites started a second. Each site takes a few DNS lookups, and home DNS filters such as Pi-hole
// refuse a device that makes more than 1,000 a minute, which would turn the rest of the run into misses.
const SITES_PER_SECOND = 3;
let nextStart = 0;
const paced = async () => {
  const now = Date.now();
  const at = Math.max(now, nextStart);
  nextStart = at + 1000 / SITES_PER_SECOND;
  if (at > now) await new Promise(r => setTimeout(r, at - now));
};
// The bundle stays small: a logo this big is a photo or a mistake, not a 64 px tile.
const MAX_CHARS = 24 * 1024;

app.disableHardwareAcceleration();
app.whenReady().then(async () => {
  const win = new BrowserWindow({ show: false, webPreferences: { sandbox: true, contextIsolation: true, nodeIntegration: false } });
  await win.loadFile(pageFile);
  const sites = readFileSync(listFile, 'utf8').split(/\r?\n/).map(l => l.trim()).filter(l => l && !l.startsWith('#'));
  const found = new Map<number, [string, string]>();
  let next = 0, done = 0;
  const started = Date.now();

  // Ranks below which every site is finished, so the first `limit` logos by rank are known and the rest can stop.
  const settled = new Set<number>();
  let low = 0;
  const enough = () => {
    while (settled.has(low)) low++;
    let n = 0;
    for (const rank of found.keys()) if (rank < low) n++;
    return n >= limit;
  };

  const one = async (site: string): Promise<string | null> => {
    const r = await fetchSiteIcon(`https://${site}`).catch(() => null);
    if (!r) return null;
    const png = await win.webContents.executeJavaScript(`renderLogo(${JSON.stringify(Buffer.from(r.bytes).toString('base64'))}, ${JSON.stringify(r.mime)})`).catch(() => null) as string | null;
    return png && png.length <= MAX_CHARS ? png : null;
  };

  const worker = async () => {
    while (next < sites.length && !enough()) {
      const rank = next++;
      const site = sites[rank];
      await paced();
      // A hung site can't hold up the run: each gets 30 s in all.
      const png = await Promise.race([one(site), new Promise<null>(res => setTimeout(() => res(null), 30_000))]);
      if (png) found.set(rank, [site, png]);
      settled.add(rank);
      if (++done % 100 === 0) console.log(`${done} sites checked, ${found.size} logos, ${Math.round((Date.now() - started) / 1000)} s`);
    }
  };
  await Promise.all(Array.from({ length: CONCURRENCY }, worker));

  // Busy sites fail now and then; each miss gets one more try.
  const missed = [...settled].filter(rank => !found.has(rank)).sort((a, b) => a - b);
  let retry = 0;
  const retryWorker = async () => {
    while (retry < missed.length && !enough()) {
      const rank = missed[retry++];
      await paced();
      const png = await Promise.race([one(sites[rank]), new Promise<null>(res => setTimeout(() => res(null), 30_000))]);
      if (png) found.set(rank, [sites[rank], png]);
    }
  };
  if (missed.length) {
    console.log(`Retrying ${missed.length} sites with no logo…`);
    await Promise.all(Array.from({ length: CONCURRENCY }, retryWorker));
  }

  const ranked = [...found].sort((a, b) => a[0] - b[0]).slice(0, limit);
  // With --merge, logos already in the file stay, and the ones fetched now are added or replaced.
  const kept: Record<string, string> = merge ? (() => { try { return JSON.parse(readFileSync(outFile, 'utf8')); } catch { return {}; } })() : {};
  for (const [, [site, png]] of ranked) kept[site] = png;
  const out: Record<string, string> = {};
  for (const site of Object.keys(kept).sort()) out[site] = kept[site];
  writeFileSync(outFile, JSON.stringify(out, null, 0).replace(/","/g, '",\n"') + '\n');
  const bytes = Buffer.byteLength(readFileSync(outFile));
  console.log(`Wrote ${Object.keys(out).length} logos (${ranked.length} fetched now) (${(bytes / 1024 / 1024).toFixed(1)} MB) to ${outFile}, from ${done} sites checked.`);
  app.exit(0);
}).catch(e => { console.error(e); app.exit(1); });
