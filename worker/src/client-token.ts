// The client token gate in front of the generation routes.
//
// `CLIENT_TOKEN` is a Worker secret the Android build carries in BuildConfig and
// sends as `x-mindurset-client`. It is a speed bump, not authentication: a token
// that ships inside an APK can be extracted from that APK, so it stops scripted
// scraping and a copied curl, not a determined attacker. The real controls are
// the rate limiter, a future Play Integrity check, and the model key staying in
// Cloudflare. See docs/decisions/0011-client-token-is-a-speed-bump.md.
//
// The gate fails open when the secret is unset, so an existing deployment keeps
// serving while the secret and the carrying build are rolled out in either
// order; once it is set, a missing or wrong header is refused before the rate
// limiter and before the body is read.

/** The header the client sends. Exact name; the Worker does not accept variants. */
export const CLIENT_TOKEN_HEADER = "x-mindurset-client";

/**
 * Whether a request may reach a generation route.
 *
 * An unset or blank secret means the deployment has not been gated yet, so every
 * request is allowed. Otherwise the header must be present and equal to the
 * secret.
 */
export function isClientAuthorized(request: Request, configured: string | undefined): boolean {
  const expected = configured ?? "";
  if (expected.trim().length === 0) return true;
  const provided = request.headers.get(CLIENT_TOKEN_HEADER);
  if (provided === null) return false;
  return tokensMatch(provided, expected);
}

/**
 * Length-independent, constant-time-ish comparison.
 *
 * A plain `===` leaves the comparison time dependent on how many leading
 * characters match, which is the classic way to recover a secret one byte at a
 * time. JS gives no hard timing guarantee, but folding every character into an
 * accumulator removes the early exit, and the length is folded into the same
 * accumulator so a shorter input is not short-circuited either.
 */
function tokensMatch(provided: string, expected: string): boolean {
  const length = Math.max(provided.length, expected.length);
  let difference = provided.length ^ expected.length;
  for (let index = 0; index < length; index += 1) {
    // `charCodeAt` is NaN past the end of a string; `| 0` folds that to 0.
    difference |= (provided.charCodeAt(index) | 0) ^ (expected.charCodeAt(index) | 0);
  }
  return difference === 0;
}
