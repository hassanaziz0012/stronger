import { Hct, SchemeTonalSpot, argbFromHex, hexFromArgb } from '@material/material-color-utilities';

/** Used until the phone has sent its wallpaper colour. */
export const DEFAULT_SEED = '#6750a4';

const ROLES = [
  'primary', 'onPrimary', 'primaryContainer', 'onPrimaryContainer',
  'secondary', 'onSecondary', 'secondaryContainer', 'onSecondaryContainer',
  'tertiary', 'onTertiary', 'tertiaryContainer', 'onTertiaryContainer',
  'error', 'onError', 'errorContainer', 'onErrorContainer',
  'surface', 'onSurface', 'onSurfaceVariant', 'surfaceDim', 'surfaceBright',
  'surfaceContainerLowest', 'surfaceContainerLow', 'surfaceContainer', 'surfaceContainerHigh', 'surfaceContainerHighest',
  'outline', 'outlineVariant', 'inverseSurface', 'inverseOnSurface', 'inversePrimary', 'scrim',
] as const;

const kebab = (s: string) => s.replace(/[A-Z]/g, (c) => '-' + c.toLowerCase());

function vars(seed: number, dark: boolean): string {
  const scheme = new SchemeTonalSpot(Hct.fromInt(seed), dark, 0);
  return ROLES.map((r) => `--md-sys-color-${kebab(r)}: ${hexFromArgb(scheme[r])};`).join('\n');
}

/** Light and dark Material You schemes from [seedHex], the same way Android derives them from the wallpaper. */
export function applyTheme(seedHex: string) {
  let seed: number;
  try { seed = argbFromHex(seedHex); } catch { seed = argbFromHex(DEFAULT_SEED); }
  let el = document.getElementById('md-theme') as HTMLStyleElement | null;
  if (!el) {
    el = document.createElement('style');
    el.id = 'md-theme';
    document.head.appendChild(el);
  }
  el.textContent = `:root { ${vars(seed, false)} }\n@media (prefers-color-scheme: dark) { :root { ${vars(seed, true)} } }`;
  const dark = matchMedia('(prefers-color-scheme: dark)').matches;
  const surface = hexFromArgb(new SchemeTonalSpot(Hct.fromInt(seed), dark, 0).surface);
  document.querySelector('meta[name="theme-color"]')?.setAttribute('content', surface);
  localStorage.setItem('seed', seedHex);
}
