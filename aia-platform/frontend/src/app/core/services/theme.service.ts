import { Injectable, computed, effect, signal } from '@angular/core';

export type ThemePreference = 'light' | 'dark' | 'system';

const STORAGE_KEY = 'aia.theme';

/**
 * Light/dark theme architecture (architecture doc §21.1).
 * The resolved theme is applied as `data-theme` on <html>; all design
 * tokens in styles/_tokens.scss switch on that attribute.
 */
@Injectable({ providedIn: 'root' })
export class ThemeService {
  readonly preference = signal<ThemePreference>(readStoredPreference());

  private readonly systemDark = signal(
    window.matchMedia('(prefers-color-scheme: dark)').matches,
  );

  /** The theme actually in effect (preference with "system" resolved). */
  readonly resolved = computed<'light' | 'dark'>(() => {
    const preference = this.preference();
    if (preference !== 'system') {
      return preference;
    }
    return this.systemDark() ? 'dark' : 'light';
  });

  constructor() {
    effect(() => {
      localStorage.setItem(STORAGE_KEY, this.preference());
      applyTheme(this.resolved());
    });

    // Follow OS theme changes while in "system" mode.
    window
      .matchMedia('(prefers-color-scheme: dark)')
      .addEventListener('change', (event) => this.systemDark.set(event.matches));
  }

  setPreference(preference: ThemePreference): void {
    this.preference.set(preference);
  }

  /** Toggles between explicit light and dark. */
  toggle(): void {
    this.preference.set(this.resolved() === 'dark' ? 'light' : 'dark');
  }
}

function readStoredPreference(): ThemePreference {
  const stored = localStorage.getItem(STORAGE_KEY);
  return stored === 'light' || stored === 'dark' || stored === 'system' ? stored : 'system';
}

function applyTheme(theme: 'light' | 'dark'): void {
  document.documentElement.setAttribute('data-theme', theme);
}
