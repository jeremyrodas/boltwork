/**
 * Filling payment forms from Credit Card items, and which Identity is "me". The same rules as Android's CardFill.kt
 * and the Apple apps, so a checkout form is understood the same way everywhere.
 */
import { identityValues } from './identityFill';
import { allFields } from './templates';
import type { Item, ItemContent } from './types';

export type CardPart = 'number' | 'name' | 'givenName' | 'familyName' | 'expiry' | 'expMonth' | 'expYear' | 'cvv' | 'type';
export type CardValues = Partial<Record<CardPart, string>> & {
  /** The expiry split up, for forms that format it their own way. */
  month?: string; year?: string;
};

/**
 * The Identity that's you: the one marked "me" (the most recently changed, if a sync left two), or failing that the
 * only Identity in the vault. Its details are offered first on every form, and it names cards that have no cardholder.
 */
export function meIdentity(items: Item[]): Item | null {
  const ids = items.filter(i => i.category === 'identity' && i.state === 'active');
  const marked = ids.filter(i => i.me).sort((a, b) => b.updatedAt - a.updatedAt);
  return marked[0] ?? (ids.length === 1 ? ids[0] : null);
}

/** "2027-05", "05/27", "5/2027" → month "05" and year "2027". */
export function parseExpiry(text: string): { month: string; year: string } | null {
  const t = text.trim();
  let m = /^(\d{4})[-/.](\d{1,2})$/.exec(t);
  if (m) return { month: m[2].padStart(2, '0'), year: m[1] };
  m = /^(\d{1,2})\s*[-/.]\s*(\d{2}|\d{4})$/.exec(t);
  if (m) return { month: m[1].padStart(2, '0'), year: m[2].length === 2 ? `20${m[2]}` : m[2] };
  return null;
}

/** A Credit Card item's details as a payment form wants them. A card without a cardholder takes your name. */
export function cardValues(card: Pick<ItemContent, 'fields' | 'sections'>, me?: Pick<ItemContent, 'fields' | 'sections'> | null): CardValues {
  const f = (id: string) => allFields(card).find(x => x.id === id)?.value.trim() ?? '';
  const meValues = me ? identityValues(me) : {};
  const name = f('cardholder') || meValues.name || '';
  const [given, ...rest] = name.split(/\s+/);
  const exp = parseExpiry(f('expiry'));
  const out: CardValues = {
    number: f('number').replace(/[\s-]/g, ''), name, givenName: given ?? '', familyName: rest.join(' '),
    cvv: f('cvv'), type: f('type'),
    ...(exp ? { expiry: `${exp.month}/${exp.year.slice(2)}`, expMonth: exp.month, expYear: exp.year, month: exp.month, year: exp.year } : {}),
  };
  for (const k of Object.keys(out) as (keyof CardValues)[]) if (!out[k]) delete out[k];
  return out;
}

const BY_HINT: Record<string, CardPart> = {
  'cc-number': 'number', 'cc-name': 'name', 'cc-given-name': 'givenName', 'cc-family-name': 'familyName',
  'cc-exp': 'expiry', 'cc-exp-month': 'expMonth', 'cc-exp-year': 'expYear', 'cc-csc': 'cvv', 'cc-type': 'type',
  // Android's autofill hints.
  'creditcardnumber': 'number', 'creditcardexpirationdate': 'expiry', 'creditcardexpirationmonth': 'expMonth',
  'creditcardexpirationyear': 'expYear', 'creditcardsecuritycode': 'cvv',
};

const WORD_RULES: [RegExp, CardPart][] = [
  [/cvv|cvc|csc|security.?code|card.?verification|cid\b/, 'cvv'],
  [/(card|cc).?(number|num|no\b)|cardnumber|ccnum|credit.?card(?!.*(name|holder))|debit.?card(?!.*(name|holder))\b/, 'number'],
  [/(exp|expir\w*).?(month|mm\b)|cc.?month|card.?month/, 'expMonth'],
  [/(exp|expir\w*).?(year|yy)|cc.?year|card.?year/, 'expYear'],
  [/expir|exp.?date|valid.?(thru|through|until)|mm.?\/?.?yy|\bexp\b/, 'expiry'],
  [/(card|cc).?holder|name.?on.?(the.?)?card|card.?name|cc.?name/, 'name'],
];

/** What a payment field asks for, from its autocomplete tokens or autofill hints and failing those its name, id or label. */
export function cardPartFor(autocomplete: string, words: string): CardPart | null {
  for (const t of autocomplete.toLowerCase().split(/\s+/).filter(Boolean).reverse()) if (BY_HINT[t]) return BY_HINT[t];
  const w = words.toLowerCase();
  if (!w.trim() || /gift|coupon|promo|loyalty|reward/.test(w)) return null;
  return WORD_RULES.find(([re]) => re.test(w))?.[1] ?? null;
}

/** The value for one field: a two-digit year where the field only takes two characters, the month as the select wants it. */
export function cardValueFor(part: CardPart, v: CardValues, maxLength = 0): string {
  if (part === 'expYear' && v.expYear && maxLength === 2) return v.expYear.slice(2);
  if (part === 'expiry' && v.month && v.year && maxLength >= 7) return `${v.month}/${v.year}`;
  return v[part] ?? '';
}
