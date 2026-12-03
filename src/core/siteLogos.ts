/**
 * Logos that ship with Boltwork, for the most visited websites (site-logos/site-logos.json, made by
 * scripts/site-logos.mjs). A login on one of these sites gets its logo without Boltwork contacting the site, so
 * they're used whether or not Website logos is on. Android reads the same file (core/SiteLogos.kt).
 */

/** Website host (no "www.") → 64 px PNG data URL. */
export type LogoBundle = Record<string, string>;

/**
 * Hosting services where each subdomain is someone else's site: their own logo would be wrong for those, so only an
 * exact match counts.
 */
const HOSTED = [
  'github.io', 'gitlab.io', 'blogspot.com', 'wordpress.com', 'tumblr.com', 'substack.com', 'herokuapp.com', 'appspot.com',
  'azurewebsites.net', 'cloudfront.net', 'amazonaws.com', 'netlify.app', 'vercel.app', 'pages.dev', 'workers.dev',
  'web.app', 'firebaseapp.com', 'wixsite.com', 'myshopify.com', 'weebly.com', 'squarespace.com', 'notion.site',
  'glitch.me', 'repl.co', 'fly.dev', 'onrender.com', 'ngrok.io', 'ngrok-free.app', 'duckdns.org', 'no-ip.org',
  'ddns.net', 'myfritz.net', 'synology.me', 'ts.net', 'zendesk.com', 'freshdesk.com',
];

/**
 * The bundled logo for a host: its own, or its parent domain's (accounts.google.com → google.com), except under
 * hosting services where subdomains belong to other people.
 */
export function bundledLogoFor(bundle: LogoBundle, host: string): string | null {
  host = host.toLowerCase().replace(/^www\./, '');
  if (Object.hasOwn(bundle, host)) return bundle[host];
  if (HOSTED.some(s => host.endsWith(`.${s}`))) return null;
  for (let h = host.slice(host.indexOf('.') + 1); h.includes('.'); h = h.slice(h.indexOf('.') + 1)) {
    if (Object.hasOwn(bundle, h)) return bundle[h];
  }
  return null;
}
