// Makes site-logos/site-logos.json: the logos that ship with Boltwork for the most visited websites, so logins on
// those sites get a logo without the app contacting them. Run it now and then (each release is plenty):
//
//   node scripts/site-logos.mjs [--limit 1000] [--list site-logos/top-sites.txt] [--out site-logos/site-logos.json] [--merge]
//
// It reads site-logos/top-sites.txt (candidates in rank order), fetches each site's logo from this computer with the
// app's own code (src/main/siteIcon.ts), draws it into the same 64 px PNG the app saves (src/renderer/logoPng.ts) in
// a hidden Electron window, and keeps the first `limit` sites that have one. Sites without a readable logo, mostly
// infrastructure domains nobody signs in to, drop out on their own. With --merge, logos already in the output file are
// kept and the new ones added (handy for a list of a few extra sites).
import { build } from 'esbuild';
import { spawnSync } from 'node:child_process';
import { mkdirSync, rmSync, writeFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import os from 'node:os';
import path from 'node:path';

const arg = (name, fallback) => { const i = process.argv.indexOf(name); return i > 0 ? process.argv[i + 1] : fallback; };
const limit = Number(arg('--limit', '1000'));
const list = arg('--list', 'site-logos/top-sites.txt');
const out = arg('--out', 'site-logos/site-logos.json');
const merge = process.argv.includes('--merge');
const work = path.join(os.tmpdir(), `boltwork-site-logos-${process.pid}`);
mkdirSync(work, { recursive: true });

try {
  const common = { bundle: true, logLevel: 'warning', sourcemap: false };
  await build({ ...common, entryPoints: ['scripts/site-logos/main.ts'], outfile: path.join(work, 'main.js'), platform: 'node', format: 'cjs', target: 'node20', external: ['electron'] });
  await build({ ...common, entryPoints: ['scripts/site-logos/page.ts'], outfile: path.join(work, 'page.js'), platform: 'browser', format: 'iife', target: 'chrome130' });
  writeFileSync(path.join(work, 'page.html'), '<!doctype html><meta charset="utf-8"><meta http-equiv="Content-Security-Policy" content="default-src \'none\'; script-src \'self\'; img-src blob:"><script src="page.js"></script>');
  const electron = createRequire(import.meta.url)('electron');
  const r = spawnSync(electron, [path.join(work, 'main.js'), path.resolve(list), path.resolve(out), path.join(work, 'page.html'), String(limit), merge ? 'merge' : 'fresh'], { stdio: 'inherit' });
  process.exitCode = r.status ?? 1;
} finally {
  rmSync(work, { recursive: true, force: true });
}
