/**
 * Website logos: the logos that ship with Boltwork (core/siteLogos.ts) come first, with no request to the site.
 * Otherwise, while Website logos is on, the main process fetches a site's own icon (main/siteIcon.ts) and here it's
 * made into a 64 px PNG (logoPng.ts), small enough to keep on the item, where it syncs, exports and shows offline.
 */
import { useEffect, useState } from 'react';
import { domainOf } from '../core/search';
import type { Item } from '../core/types';
import { api } from './api';
import { logoPng } from './logoPng';
import { useApp } from './state';

/** The logo fetched from a website, as a PNG data URL, or null if it has none Boltwork can read. */
export async function siteIconFor(url: string): Promise<string | null> {
  const r = await api.fetchSiteIcon(url).catch(() => null);
  return r ? logoPng(r.bytes, r.mime) : null;
}

/** A host's logo: the bundled one, or with Website logos on, the site's own. */
export async function logoForHost(host: string, url: string, fetchOnline: boolean): Promise<string | null> {
  const bundled = (await api.bundledSiteIcons([host]).catch(() => ({} as Record<string, string>)))[host];
  if (bundled) return bundled;
  return fetchOnline ? siteIconFor(url) : null;
}

/** The host whose logo an item should show: its first website's. */
export const iconHostOf = (item: Pick<Item, 'urls'>) => (item.urls[0]?.url.trim() ? domainOf(item.urls[0].url) : '');

// Sites with no readable logo, so they aren't asked again for a week. Kept per device; it's only a hint.
const MISSES_KEY = 'siteIconMisses';
const WEEK = 7 * 24 * 3600_000;
function misses(): Record<string, number> {
  try { return JSON.parse(localStorage.getItem(MISSES_KEY) ?? '{}') as Record<string, number>; } catch { return {}; }
}
function noteMiss(host: string) {
  try {
    const m = misses();
    m[host] = Date.now();
    for (const [h, at] of Object.entries(m)) if (Date.now() - at > WEEK) delete m[h];
    localStorage.setItem(MISSES_KEY, JSON.stringify(m));
  } catch { /* storage unavailable: just ask again next time */ }
}

let running = false;
/** Hosts with no bundled logo, so they aren't looked up again on every change. */
const notBundled = new Set<string>();

/**
 * Gives logins that have no logo yet theirs: the bundled one when there is one, and while Website logos is on, the
 * site's own, a few sites at a time. New and edited logins get theirs in the editor; this covers everything saved
 * before.
 */
export function useSiteIconBackfill() {
  const { data, settings, app } = useApp();
  const on = !!settings && app?.platform !== 'web' && !app?.locked;
  const online = !!settings?.downloadIcons;
  const [round, setRound] = useState(0);
  useEffect(() => {
    if (!on || !data || running) return;
    const recent = misses();
    const byHost = new Map<string, Item[]>();
    for (const item of data.items) {
      if (item.state === 'deleted' || (item.icon && !item.iconHost)) continue;
      const host = iconHostOf(item);
      if (!host || item.iconHost === host) continue;
      if (notBundled.has(host) && (!online || Date.now() - (recent[host] ?? 0) < WEEK)) continue;
      byHost.set(host, [...(byHost.get(host) ?? []), item]);
    }
    if (!byHost.size) return;
    running = true;
    void (async () => {
      let more = false;
      try {
        // Bundled logos first: no network, so all of them at once.
        const unknown = [...byHost.keys()].filter(h => !notBundled.has(h));
        const bundled = unknown.length ? await api.bundledSiteIcons(unknown).catch(() => ({} as Record<string, string>)) : {};
        for (const host of unknown) {
          const icon = bundled[host];
          if (!icon) { notBundled.add(host); continue; }
          for (const item of byHost.get(host)!) await api.setSiteIcon(item.id, host, icon).catch(() => undefined);
          byHost.delete(host);
        }
        if (!online) return;
        const rest = [...byHost].filter(([host]) => Date.now() - (recent[host] ?? 0) >= WEEK);
        const queue = rest.slice(0, 40);
        more = rest.length > queue.length;
        const worker = async () => {
          for (let next = queue.shift(); next; next = queue.shift()) {
            const [host, items] = next;
            const icon = await siteIconFor(items[0].urls[0].url);
            if (!icon) { noteMiss(host); continue; }
            for (const item of items) await api.setSiteIcon(item.id, host, icon).catch(() => undefined);
          }
        };
        await Promise.all([worker(), worker(), worker()]);
      } finally {
        running = false;
        if (more) setRound(r => r + 1);
      }
    })();
  }, [on, online, data, round]);
}
