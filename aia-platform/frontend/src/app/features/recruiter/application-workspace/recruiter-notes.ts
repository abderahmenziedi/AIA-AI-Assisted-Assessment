import { ChangeDetectionStrategy, Component, ElementRef, ViewChild, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { ApplicationWorkspaceStore } from './application-workspace.store';

/**
 * Internal recruiter notes (P10 §16/§17): professional, concise, never
 * visible to candidates. Editing and deleting are author-only — the
 * backend enforces it and the UI only offers the actions on own notes.
 */
@Component({
  selector: 'aia-recruiter-notes',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe],
  templateUrl: './recruiter-notes.html',
  styleUrl: './recruiter-notes.scss',
})
export class RecruiterNotes {
  readonly store = inject(ApplicationWorkspaceStore);

  @ViewChild('composer') composer?: ElementRef<HTMLTextAreaElement>;

  readonly draft = signal('');
  readonly editingId = signal<string | null>(null);
  readonly editDraft = signal('');
  readonly confirmingDeleteId = signal<string | null>(null);

  /** Moves keyboard focus into the composer (header "Add note" action). */
  focusComposer(): void {
    this.composer?.nativeElement.focus();
  }

  draftChanged(event: Event): void {
    this.draft.set((event.target as HTMLTextAreaElement).value);
  }

  editDraftChanged(event: Event): void {
    this.editDraft.set((event.target as HTMLTextAreaElement).value);
  }

  save(): void {
    const body = this.draft().trim();
    if (!body || this.store.busy()) {
      return;
    }
    this.store.addNote(body, (ok) => {
      if (ok) {
        this.draft.set('');
      }
    });
  }

  startEdit(noteId: string, body: string): void {
    this.editingId.set(noteId);
    this.editDraft.set(body);
    this.confirmingDeleteId.set(null);
  }

  cancelEdit(): void {
    this.editingId.set(null);
    this.editDraft.set('');
  }

  saveEdit(): void {
    const noteId = this.editingId();
    const body = this.editDraft().trim();
    if (!noteId || !body || this.store.busy()) {
      return;
    }
    this.store.editNote(noteId, body, (ok) => {
      if (ok) {
        this.cancelEdit();
      }
    });
  }

  confirmDelete(noteId: string): void {
    this.confirmingDeleteId.set(noteId);
  }

  deleteNote(noteId: string): void {
    this.confirmingDeleteId.set(null);
    this.store.deleteNote(noteId);
  }
}
