/**
 * Filling names and addresses from Identity items. The same rules as Android's IdentityFill.kt and the Apple
 * apps' IdentityFill.swift, so a form is understood the same way everywhere.
 */
import { allFields } from './templates';
import type { ItemContent } from './types';

export type IdentityPart =
  | 'name' | 'givenName' | 'middleName' | 'familyName' | 'email' | 'phone' | 'company'
  | 'street' | 'street2' | 'city' | 'state' | 'postalCode' | 'country' | 'birthDate';

export type IdentityValues = Partial<Record<IdentityPart, string>>;

/** An Identity item's details as a form wants them, with the free-text address split into its parts. */
export function identityValues(item: Pick<ItemContent, 'fields' | 'sections'>): IdentityValues {
  const f = (id: string) => allFields(item).find(x => x.id === id)?.value.trim() ?? '';
  const given = f('firstName'), middle = f('initial'), family = f('lastName');
  const out: IdentityValues = {
    givenName: given, middleName: middle, familyName: family,
    name: [given, middle, family].filter(Boolean).join(' '),
    email: f('email'), phone: f('phone'), company: f('company'), birthDate: f('birthDate'),
    ...splitAddress(f('address')),
  };
  for (const k of Object.keys(out) as IdentityPart[]) if (!out[k]) delete out[k];
  return out;
}

const POSTAL = /^(.*?)[,\s]+([A-Za-z][A-Za-z .]*?)\.?\s+(\d{5}(?:-\d{4})?|[A-Za-z]\d[A-Za-z] ?\d[A-Za-z]\d)$/;
const POSTAL_FIRST = /^(\d{4,6}(?:-\d{3,4})?)\s+(.+)$/;

/** Splits a free-text address ("12 Oak St\nApt 4\nSpringfield, IL 62704"). Lines it can't place stay in the street. */
export function splitAddress(text: string): IdentityValues {
  let lines = text.split(/[\n;]/).map(l => l.trim().replace(/,$/, '')).filter(Boolean);
  if (!lines.length) return {};
  if (lines.length === 1) {
    const parts = lines[0].split(',').map(p => p.trim()).filter(Boolean);
    if (parts.length >= 3) lines = [...parts.slice(0, -2), `${parts[parts.length - 2]}, ${parts[parts.length - 1]}`];
    else if (parts.length === 2) lines = parts;
  }
  const out: IdentityValues = {};
  let rest = lines;
  // A last line with no digits after a city line is the country.
  if (rest.length >= 3 && !/\d/.test(rest[rest.length - 1]) && (POSTAL.test(rest[rest.length - 2]) || POSTAL_FIRST.test(rest[rest.length - 2]))) {
    out.country = rest[rest.length - 1];
    rest = rest.slice(0, -1);
  }
  const cityLine = rest[rest.length - 1];
  const us = POSTAL.exec(cityLine), eu = POSTAL_FIRST.exec(cityLine);
  if (rest.length >= 2 && us) {
    out.city = us[1].trim().replace(/,$/, '');
    out.state = us[2].trim();
    out.postalCode = us[3].toUpperCase();
    rest = rest.slice(0, -1);
  } else if (rest.length >= 2 && eu) {
    out.postalCode = eu[1];
    out.city = eu[2].trim();
    rest = rest.slice(0, -1);
  }
  out.street = rest[0];
  if (rest.length > 1) out.street2 = rest.slice(1).join(', ');
  return out;
}

const BY_HINT: Record<string, IdentityPart> = {
  'name': 'name', 'given-name': 'givenName', 'additional-name': 'middleName', 'family-name': 'familyName',
  'email': 'email', 'tel': 'phone', 'tel-national': 'phone', 'organization': 'company',
  'street-address': 'street', 'address-line1': 'street', 'address-line2': 'street2',
  'address-level2': 'city', 'address-level1': 'state', 'postal-code': 'postalCode',
  'country': 'country', 'country-name': 'country', 'bday': 'birthDate',
};

const WORD_RULES: [RegExp, IdentityPart][] = [
  [/e-?mail/, 'email'],
  [/phone|tel\b|mobile|cell/, 'phone'],
  [/first.?name|fname|given|forename/, 'givenName'],
  [/middle.?(name|initial)|mname/, 'middleName'],
  [/last.?name|lname|surname|family.?name/, 'familyName'],
  [/company|organi[sz]ation|employer|business.?name/, 'company'],
  [/full.?name|your name|^name$|\bname\b(?!.*(user|company|account|login))/, 'name'],
  [/address.?(line)?.?2|addr2|apt|suite|unit/, 'street2'],
  [/address.?(line)?.?1|addr1|street|^address$|\baddress\b/, 'street'],
  [/city|town|locality/, 'city'],
  [/state|province|region|county/, 'state'],
  [/zip|postal|post.?code/, 'postalCode'],
  [/country/, 'country'],
  [/birth|bday|dob/, 'birthDate'],
];

/** What a form field asks for, from its autocomplete tokens and failing those its name, id or label. */
export function identityPartFor(autocomplete: string, words: string): IdentityPart | null {
  // "shipping address-line1", "section-x billing postal-code": the last token is the field.
  const tokens = autocomplete.toLowerCase().split(/\s+/).filter(Boolean);
  for (const t of [...tokens].reverse()) if (BY_HINT[t]) return BY_HINT[t];
  if (tokens.some(t => /^(username|current-password|new-password|one-time-code|cc-)/.test(t))) return null;
  const w = words.toLowerCase();
  if (!w.trim()) return null;
  if (/pass|captcha|search|coupon|promo|card|cvv|cvc|otp|code(?!.*(zip|postal))/.test(w) && !/zip|postal/.test(w)) return null;
  return WORD_RULES.find(([re]) => re.test(w))?.[1] ?? null;
}
