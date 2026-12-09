/** Finds login fields on a page. Heuristics, kept deliberately simple and conservative. */
import { identityPartFor, type IdentityPart, type IdentityValues } from '../core/identityFill';
import { cardPartFor, cardValueFor, type CardPart, type CardValues } from '../core/cardFill';

export type FieldKind = 'username' | 'password' | 'otp';

const hintOf = (el: HTMLInputElement) =>
  [el.autocomplete, el.name, el.id, el.placeholder, el.getAttribute('aria-label') ?? '', el.labels?.[0]?.textContent ?? ''].join(' ').toLowerCase();

export function isVisible(el: Element): boolean {
  const r = el.getBoundingClientRect();
  if (r.width < 2 || r.height < 2) return false;
  const s = getComputedStyle(el);
  return s.visibility !== 'hidden' && s.display !== 'none' && Number(s.opacity) > 0.05;
}

const usable = (el: HTMLInputElement) => !el.disabled && !el.readOnly && isVisible(el);

export function isPassword(el: unknown): el is HTMLInputElement {
  return el instanceof HTMLInputElement && el.type === 'password' && usable(el);
}

export function isOtp(el: unknown): el is HTMLInputElement {
  if (!(el instanceof HTMLInputElement) || !['text', 'tel', 'number', ''].includes(el.type) || !usable(el)) return false;
  if (el.autocomplete === 'one-time-code') return true;
  const h = hintOf(el);
  return /\b(otp|totp|2fa|mfa|one.?time|verification.?code|security.?code|auth(entication)?.?code|passcode|2-step|two.?factor)\b/.test(h)
    || (/\bcode\b/.test(h) && el.maxLength > 0 && el.maxLength <= 8);
}

export function isUsername(el: unknown): el is HTMLInputElement {
  if (!(el instanceof HTMLInputElement) || !['text', 'email', 'tel', ''].includes(el.type) || !usable(el)) return false;
  if (isOtp(el as unknown)) return false;
  const h = hintOf(el);
  if (/search|query|captcha|coupon|promo|address|city|zip|postal/.test(h)) return false;
  return el.type === 'email' || /\b(username|email)\b/.test(el.autocomplete) || /user|e-?mail|login|account|identifier|phone|member/.test(h);
}

function inputsIn(scope: ParentNode): HTMLInputElement[] {
  return [...scope.querySelectorAll('input')];
}

/** The username field that belongs with a password field: the closest plausible text field before it. */
export function usernameFor(pw: HTMLInputElement): HTMLInputElement | null {
  const scope = pw.form ?? document;
  const all = inputsIn(scope);
  const before = all.slice(0, all.indexOf(pw)).reverse();
  return before.find(isUsername)
    ?? before.find(el => ['text', 'email', 'tel', ''].includes(el.type) && usable(el) && !isOtp(el))
    ?? null;
}

export interface LoginFields { username: HTMLInputElement | null; passwords: HTMLInputElement[]; otp: HTMLInputElement | null }

/** Fields to fill, preferring the form that contains `anchor`. */
export function loginFields(anchor?: Element | null): LoginFields {
  const scope: ParentNode = (anchor instanceof HTMLInputElement && anchor.form) || document;
  const all = inputsIn(scope);
  const pws = all.filter(isPassword);
  // Sign-up and change-password forms mark new passwords; only fill current ones (or any, if none are marked).
  const current = pws.filter(p => p.autocomplete !== 'new-password');
  const passwords = (current.length ? current : []).slice(0, 1);
  let username: HTMLInputElement | null = null;
  if (passwords[0]) username = usernameFor(passwords[0]);
  else if (anchor && isUsername(anchor)) username = anchor;
  else username = all.find(isUsername) ?? null;
  const otp = anchor && isOtp(anchor) ? anchor : all.find(isOtp) ?? null;
  return { username, passwords, otp };
}

const NEW_HINT = /\bnew\b|create|choose|confirm|repeat|retype|re-?enter|verify|sign.?up|register/;

/** A field for a password being made up now (sign-up, or a new password on a change-password form). */
export function isNewPassword(el: unknown): el is HTMLInputElement {
  if (!isPassword(el) || el.autocomplete === 'current-password') return false;
  return el.autocomplete === 'new-password' || NEW_HINT.test(hintOf(el));
}

/** Every new-password field next to `pw` (the password and its "confirm" box), to fill with the same one. */
export function newPasswordFields(pw: HTMLInputElement): HTMLInputElement[] {
  const all = inputsIn(pw.form ?? document).filter(isPassword);
  const fresh = all.filter(isNewPassword);
  return fresh.includes(pw) ? fresh : [pw];
}

export function kindOf(el: unknown): FieldKind | null {
  if (isPassword(el)) return el.autocomplete === 'new-password' ? null : 'password';
  if (isOtp(el)) return 'otp';
  if (isUsername(el)) return 'username';
  return null;
}

/** Sets a value the way typing would, so frameworks (React, Vue, Angular) notice. */
export function setValue(el: HTMLInputElement, value: string) {
  el.focus();
  const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!;
  setter.call(el, value);
  el.dispatchEvent(new Event('input', { bubbles: true }));
  el.dispatchEvent(new Event('change', { bubbles: true }));
}

/** What the user is submitting: a filled password and the username next to it. */
export function captureLogin(scope: ParentNode): { username: string; password: string } | null {
  const pws = inputsIn(scope).filter(el => el.type === 'password' && el.value);
  if (!pws.length) return null;
  // On sign-up / change-password forms the last password field is usually the new one.
  const newOnes = pws.filter(p => p.autocomplete === 'new-password');
  const pw = newOnes.length ? newOnes[newOnes.length - 1] : pws[0];
  return { username: usernameFor(pw)?.value.trim() ?? '', password: pw.value };
}

/** On "enter your email first" pages, the username being submitted. */
export function captureUsernameStep(scope: ParentNode): string {
  const inputs = inputsIn(scope);
  if (inputs.some(el => el.type === 'password' && isVisible(el))) return '';
  return inputs.find(el => isUsername(el) && el.value.trim())?.value.trim() ?? '';
}

// ---------- names and addresses ----------

type Fillable = HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement;
const TEXTISH = ['text', 'email', 'tel', 'search', ''];

function wordsOf(el: Fillable) {
  return [el.name, el.id, (el as HTMLInputElement).placeholder ?? '', el.getAttribute('aria-label') ?? '', el.labels?.[0]?.textContent ?? ''].join(' ');
}

/** What personal detail a field asks for, or null. */
export function identityPart(el: unknown): IdentityPart | null {
  if (el instanceof HTMLInputElement) { if (!TEXTISH.includes(el.type) || !usable(el)) return null; }
  else if (el instanceof HTMLSelectElement || el instanceof HTMLTextAreaElement) { if (el.disabled || !isVisible(el)) return null; }
  else return null;
  if (el instanceof HTMLInputElement && (el.type === 'search' || isOtp(el))) return null;
  return identityPartFor(el.autocomplete ?? '', wordsOf(el));
}

function identityFields(scope: ParentNode): { el: Fillable; part: IdentityPart }[] {
  return [...scope.querySelectorAll<Fillable>('input, select, textarea')]
    .map(el => ({ el, part: identityPart(el) }))
    .filter((f): f is { el: Fillable; part: IdentityPart } => f.part !== null);
}

/** Whether `field` is on a form asking for personal details (a name or address, not only an email), with no password. */
export function wantsIdentity(field: Element): boolean {
  const scope: ParentNode = (field as HTMLInputElement).form ?? document;
  if ([...scope.querySelectorAll('input')].some(isPassword)) return false;
  return identityFields(scope).some(f => f.part !== 'email' && f.part !== 'phone');
}

function pickOption(sel: HTMLSelectElement, value: string): boolean {
  const v = value.trim().toLowerCase();
  const o = [...sel.options].find(o => o.value.toLowerCase() === v || o.text.trim().toLowerCase() === v);
  if (!o) return false;
  sel.value = o.value;
  sel.dispatchEvent(new Event('input', { bubbles: true }));
  sel.dispatchEvent(new Event('change', { bubbles: true }));
  return true;
}

/** Fills each empty personal-detail field near `anchor` (and `anchor` itself). Returns how many were filled. */
export function fillIdentity(values: IdentityValues, anchor: Element): number {
  const scope: ParentNode = (anchor as HTMLInputElement).form ?? document;
  const fields = identityFields(scope);
  // A form with separate first and last name boxes wants those, not the full name in each.
  const split = fields.some(f => f.part === 'givenName' || f.part === 'familyName');
  // One street box and no second line: the whole street.
  const oneStreet = !fields.some(f => f.part === 'street2');
  let n = 0;
  for (const { el, part } of fields) {
    if (el !== anchor && el.value.trim()) continue;
    let v = part === 'name' && split ? '' : values[part];
    if (part === 'street' && oneStreet && values.street2) v = `${values.street}, ${values.street2}`;
    if (!v) continue;
    if (el instanceof HTMLSelectElement) { if (pickOption(el, v)) n++; continue; }
    if (el instanceof HTMLTextAreaElement) {
      const setter = Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value')!.set!;
      setter.call(el, v);
      el.dispatchEvent(new Event('input', { bubbles: true }));
      el.dispatchEvent(new Event('change', { bubbles: true }));
    } else setValue(el, v);
    n++;
  }
  (anchor as HTMLElement).focus?.();
  return n;
}

// ---------- payment cards ----------

/** What a payment field asks for (card number, name on card, expiry, security code), or null. */
export function cardPart(el: unknown): CardPart | null {
  if (el instanceof HTMLInputElement) { if (!['text', 'tel', 'number', 'password', ''].includes(el.type) || !usable(el)) return null; }
  else if (el instanceof HTMLSelectElement) { if (el.disabled || !isVisible(el)) return null; }
  else return null;
  return cardPartFor(el.autocomplete ?? '', wordsOf(el));
}

function cardFields(scope: ParentNode): { el: HTMLInputElement | HTMLSelectElement; part: CardPart }[] {
  return [...scope.querySelectorAll<HTMLInputElement | HTMLSelectElement>('input, select')]
    .map(el => ({ el, part: cardPart(el) }))
    .filter((f): f is { el: HTMLInputElement | HTMLSelectElement; part: CardPart } => f.part !== null);
}

/** A month or year select: matches "05", "5", "May" or "2027"/"27". */
function pickCardOption(sel: HTMLSelectElement, part: CardPart, v: CardValues): boolean {
  if (part === 'expMonth' && v.month) {
    const n = Number(v.month);
    const name = new Date(2000, n - 1, 1).toLocaleString('en', { month: 'long' }).toLowerCase();
    const o = [...sel.options].find(o => Number(o.value) === n || Number(o.text.trim()) === n || o.text.trim().toLowerCase().startsWith(name.slice(0, 3)));
    if (!o) return false;
    sel.value = o.value;
  } else if (part === 'expYear' && v.year) {
    const o = [...sel.options].find(o => o.value === v.year || o.text.trim() === v.year || o.value === v.year!.slice(2) || o.text.trim() === v.year!.slice(2));
    if (!o) return false;
    sel.value = o.value;
  } else return pickOption(sel, cardValueFor(part, v));
  sel.dispatchEvent(new Event('input', { bubbles: true }));
  sel.dispatchEvent(new Event('change', { bubbles: true }));
  return true;
}

/** Fills each empty payment field near `anchor` (and `anchor` itself). Returns how many were filled. */
export function fillCard(values: CardValues, anchor: Element): number {
  const scope: ParentNode = (anchor as HTMLInputElement).form ?? document;
  const fields = cardFields(scope);
  const split = fields.some(f => f.part === 'givenName' || f.part === 'familyName');
  let n = 0;
  for (const { el, part } of fields) {
    if (el !== anchor && el.value.trim()) continue;
    if (el instanceof HTMLSelectElement) { if (pickCardOption(el, part, values)) n++; continue; }
    const v = part === 'name' && split ? '' : cardValueFor(part, values, el.maxLength > 0 ? el.maxLength : 0);
    if (!v) continue;
    setValue(el, v);
    n++;
  }
  (anchor as HTMLElement).focus?.();
  return n;
}
