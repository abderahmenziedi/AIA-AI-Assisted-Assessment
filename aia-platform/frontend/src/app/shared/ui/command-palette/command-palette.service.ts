import { Injectable, signal } from '@angular/core';

const RECENTS_KEY = 'aia.palette.recents';
const RECENTS_MAX = 4;

/**
 * State for the global command palette (Ctrl/Cmd+K). The palette itself is
 * rendered once by the app shell; any surface can open it through this
 * service. Recently used command ids persist across sessions so the empty
 * query state stays personally relevant.
 */
@Injectable({ providedIn: 'root' })
export class CommandPaletteService {
  readonly isOpen = signal(false);
  readonly recentIds = signal<string[]>(readRecents());

  open(): void {
    this.isOpen.set(true);
  }

  close(): void {
    this.isOpen.set(false);
  }

  toggle(): void {
    this.isOpen.update((open) => !open);
  }

  recordUse(commandId: string): void {
    const next = [commandId, ...this.recentIds().filter((id) => id !== commandId)].slice(
      0,
      RECENTS_MAX,
    );
    this.recentIds.set(next);
    try {
      localStorage.setItem(RECENTS_KEY, JSON.stringify(next));
    } catch {
      // Storage unavailable (private mode) — recents just stay in-memory.
    }
  }
}

function readRecents(): string[] {
  try {
    const raw = localStorage.getItem(RECENTS_KEY);
    const parsed: unknown = raw ? JSON.parse(raw) : [];
    return Array.isArray(parsed) ? parsed.filter((id): id is string => typeof id === 'string') : [];
  } catch {
    return [];
  }
}
