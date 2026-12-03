/**
 * Where a saved website's login fills, the way 1Password asks it: anywhere on the site's domain (the default), or
 * only on exactly that site. Used by the browser extension's matching (browserBridge.ts) and by the editors.
 */
import { baseDomain, domainOf } from './search';
import type { ItemUrl } from './types';

/** How a page matches a saved website: the same site, another site on its domain, or not at all. */
export function pageMatch(u: Pick<ItemUrl, 'url' | 'match'>, pageHost: string): 'exact' | 'domain' | null {
  const h = domainOf(u.url);
  if (!h || !pageHost) return null;
  if (h === pageHost) return 'exact';
  return u.match !== 'host' && baseDomain(h) === baseDomain(pageHost) ? 'domain' : null;
}

/** The two choices for a website, worded for it: "anywhere on example.com" / "only on accounts.example.com". */
export function matchChoices(url: string): { domain: string; host: string } | null {
  const host = domainOf(url);
  if (!host || !host.includes('.')) return null;
  const base = baseDomain(host);
  return { domain: `anywhere on ${base}`, host: host === base ? `only on ${host}, not its subdomains` : `only on ${host}` };
}
