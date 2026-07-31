/**
 * Taller than this, relative to its width, and the screenshot is a stitched scrolling
 * capture rather than one screen. A phone screen is about 2.2:1; a stitched one runs to
 * 15:1.
 *
 * The repository stores no "this view scrolls" flag — the stitched screenshot *is* the
 * record — so both places that care (the detail canvas, which scrolls inside its own
 * frame, and the listing card, which crops and badges) read it off the image's natural
 * size and must agree on where the line falls.
 */
export const TALL_ASPECT = 3;

export function isTallCapture(natural: { width: number; height: number } | null): boolean {
  return natural != null && natural.height / natural.width > TALL_ASPECT;
}
