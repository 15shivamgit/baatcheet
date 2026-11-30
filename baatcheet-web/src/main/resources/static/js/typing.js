// Typing indicator text (T3.01, FR-301). Pure function, no DOM: the smoke test imports it in the browser.

/**
 * "alice is typing…", "alice and bob are typing…", "alice, bob and carol are typing…",
 * "alice, bob and 2 others are typing…"; empty string for nobody.
 */
export function typingText(names) {
  const n = names.length;
  if (n === 0) return '';
  if (n === 1) return `${names[0]} is typing…`;
  if (n === 2) return `${names[0]} and ${names[1]} are typing…`;
  if (n === 3) return `${names[0]}, ${names[1]} and ${names[2]} are typing…`;
  return `${names[0]}, ${names[1]} and ${n - 2} others are typing…`;
}

/** How long an indicator stays without a refresh, and how often a client may refresh it. */
export const TYPING_EXPIRES_MS = 5000;
export const TYPING_REFRESH_MS = 2000;
