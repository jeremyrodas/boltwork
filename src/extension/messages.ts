/** Messages between the extension's popup, content scripts and service worker. */

export type ExtMessage =
  | { type: 'popupState' }
  | { type: 'pair'; code: string; name: string }
  | { type: 'open' }
  // Quick unlock without leaving the browser. A PIN only ever comes from the popup.
  | { type: 'unlock'; pin?: string }
  | { type: 'matches'; url?: string }
  | { type: 'search'; query: string }
  | { type: 'fill'; id: string; explicit?: boolean }
  | { type: 'copy'; id: string }
  | { type: 'saveCandidate'; username: string; password: string }
  | { type: 'rememberUsername'; username: string }
  | { type: 'pendingSave' }
  | { type: 'saveDecision'; key: string; action: 'save' | 'dismiss' | 'never'; match?: 'host' }
  | { type: 'neverSaveList' }
  | { type: 'removeNeverSave'; host: string }
  | { type: 'unpair' }
  // A strong password from Boltwork's generator (popup's new-login form, and new-password fields on pages).
  | { type: 'generate' }
  | { type: 'identities' }
  | { type: 'identityFill'; id: string }
  | { type: 'cards' }
  | { type: 'cardFill'; id: string }
  // A page's "Choose from Boltwork…": opens the toolbar popup to search every login.
  | { type: 'openPopup' }
  // The popup's new-login form. Only the popup may send it.
  | { type: 'createLogin'; url: string; title: string; username: string; password: string; fill?: boolean; match?: 'host' }
  // Passkeys (from webauthn-relay.ts in top-level pages; the page URL comes from Chrome, not the message).
  | { type: 'passkeyCreate'; request: Record<string, unknown> }
  | { type: 'passkeyGet'; request: Record<string, unknown>; conditional?: boolean; credentialId?: string }
  | { type: 'passkeyList'; rpId?: string };

/** Messages the service worker sends to content scripts. */
export type TabMessage =
  | { type: 'doFill'; creds: Creds }
  | { type: 'fillBest' }
  | { type: 'showSave'; pending: PublicPendingSave };

export interface Creds { username: string; password: string; totp: string }

export interface PendingSave {
  key: string; at: number; url: string; host: string; username: string; password: string;
  status: 'new' | 'update'; id?: string; title: string;
}

export type PublicPendingSave = Pick<PendingSave, 'key' | 'host' | 'username' | 'status' | 'title'>;

export interface PopupState {
  state: 'no-host' | 'not-running' | 'unpaired' | 'locked' | 'ready' | 'error';
  detail?: string;
  /** While locked: the quick unlock the popup can offer. */
  quick?: 'pin' | 'hello' | null;
}
