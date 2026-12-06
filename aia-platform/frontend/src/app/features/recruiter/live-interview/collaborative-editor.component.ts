import {
  ChangeDetectionStrategy,
  Component,
  OnDestroy,
  OnInit,
  afterNextRender,
  inject,
  signal,
  viewChild,
  ElementRef,
} from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';

import { EditorView, keymap, lineNumbers, highlightActiveLine, drawSelection, dropCursor } from '@codemirror/view';
import { Annotation, Compartment, EditorState, Transaction } from '@codemirror/state';
import { defaultKeymap, history, historyKeymap, indentWithTab } from '@codemirror/commands';
import { bracketMatching, defaultHighlightStyle, foldGutter, foldKeymap, indentOnInput, syntaxHighlighting, LanguageSupport } from '@codemirror/language';
import { javascript } from '@codemirror/lang-javascript';
import { python } from '@codemirror/lang-python';
import { java } from '@codemirror/lang-java';
import { autocompletion, closeBrackets, closeBracketsKeymap } from '@codemirror/autocomplete';
import { highlightSelectionMatches, searchKeymap } from '@codemirror/search';

import { LiveInterviewRoomService } from './live-interview-room.service';
import { LiveInterviewApiService } from '../data/live-interview.api';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { EditorOpBroadcast, EditorOpPayload } from '../data/live-interview.models';

/** Marks transactions that re-apply a remote op (never echoed back). */
const REMOTE = Annotation.define<boolean>();

type EditorLanguage = 'javascript' | 'python' | 'java';

const LANGUAGE_EXTENSIONS: Record<EditorLanguage, () => LanguageSupport> = {
  javascript: () => javascript(),
  python: () => python(),
  java: () => java(),
};

const LANGUAGE_LABELS: { value: EditorLanguage; label: string }[] = [
  { value: 'javascript', label: 'JavaScript' },
  { value: 'python', label: 'Python' },
  { value: 'java', label: 'Java' },
];

/**
 * Shared collaborative code editor (CodeMirror 6) for the live interview room (B1).
 *
 * <p>Keyed to the room's STOMP signaling: local edits are sent as replace ops,
 * remote ops are applied through the same document path. The server is
 * authoritative — ops are stamped with a sequence number and this component
 * only applies ops newer than its snapshot. While local edits await
 * acknowledgement, remote ops are queued and flushed once the echo arrives, so
 * concurrent typing stays consistent except under simultaneous overlapping
 * edits (documented PFE limitation).</p>
 */
@Component({
  selector: 'app-collaborative-editor',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [CommonModule, FormsModule],
  templateUrl: './collaborative-editor.component.html',
  styleUrl: './collaborative-editor.component.scss',
})
export class CollaborativeEditorComponent implements OnInit, OnDestroy {
  private readonly room = inject(LiveInterviewRoomService);
  private readonly api = inject(LiveInterviewApiService);
  private readonly orgContext = inject(OrgContextService);
  private readonly host = viewChild.required<ElementRef<HTMLDivElement>>('host');

  protected readonly languages = LANGUAGE_LABELS;
  protected readonly language = signal<EditorLanguage>('javascript');
  protected readonly loading = signal(true);
  protected readonly error = signal<string | null>(null);

  private readonly languageCompartment = new Compartment();
  private view: EditorView | null = null;
  private unregister: (() => void) | null = null;
  private registered = false;

  /** Highest server op sequence known to this client. */
  private lastAppliedSeq = 0;
  /** Snapshot content to load once the editor host exists. */
  private snapshotContent = '';
  private snapshotReady = false;
  /** Local ops awaiting the server echo (by clientOpId). */
  private readonly pendingOps = new Map<string, EditorOpPayload>();
  /** Remote ops waiting for our pending local edits to be acknowledged. */
  private readonly pendingRemote: EditorOpBroadcast[] = [];

  constructor() {
    afterNextRender(() => this.ensureView());
  }

  ngOnInit(): void {
    void this.load();
  }

  ngOnDestroy(): void {
    this.unregister?.();
    this.unregister = null;
    this.registered = false;
    this.view?.destroy();
    this.view = null;
  }

  protected changeLanguage(): void {
    this.view?.dispatch({
      effects: this.languageCompartment.reconfigure(LANGUAGE_EXTENSIONS[this.language()]()),
    });
  }

  protected retry(): void {
    this.error.set(null);
    this.loading.set(true);
    void this.load();
  }

  // ------------------------------------------------------------------
  // Loading
  // ------------------------------------------------------------------

  private async load(): Promise<void> {
    const orgId = this.orgContext.orgId();
    const interviewId = this.room.interview()?.id;
    if (!orgId || !interviewId) {
      this.error.set('Not connected to an interview room.');
      this.loading.set(false);
      return;
    }

    try {
      const snapshot = await this.api.getEditor(orgId, interviewId).toPromise();
      if (!snapshot) {
        throw new Error('Empty editor snapshot');
      }
      this.snapshotContent = snapshot.content ?? '';
      this.snapshotReady = true;
      this.lastAppliedSeq = snapshot.opSequence;
      this.applySnapshotToExistingView();

      if (!this.registered) {
        // Register AFTER the snapshot so buffered ops are replayed against the
        // fetched document and filtered by sequence number.
        this.registered = true;
        this.unregister = this.room.onEditorOp((op) => this.onRemoteOp(op));
      }
      this.loading.set(false);
    } catch (err) {
      console.error('[Editor] Failed to load document:', err);
      this.error.set('Could not load the shared document.');
      this.loading.set(false);
    }
  }

  /** Creates the editor on first render; loads the snapshot if it arrived. */
  private ensureView(): void {
    if (this.view) return;
    this.view = new EditorView({
      state: EditorState.create({
        doc: this.snapshotReady ? this.snapshotContent : '',
        extensions: [
          lineNumbers(),
          highlightActiveLine(),
          drawSelection(),
          dropCursor(),
          history(),
          foldGutter(),
          indentOnInput(),
          bracketMatching(),
          closeBrackets(),
          autocompletion(),
          highlightSelectionMatches(),
          syntaxHighlighting(defaultHighlightStyle),
          keymap.of([
            ...closeBracketsKeymap,
            ...defaultKeymap,
            ...historyKeymap,
            ...foldKeymap,
            ...searchKeymap,
            indentWithTab,
          ]),
          this.languageCompartment.of(javascript()),
          EditorView.updateListener.of((update) => this.onUpdate(update)),
        ],
      }),
      parent: this.host().nativeElement,
    });
  }

  /** Fills the already-created (empty) view once the snapshot returns. */
  private applySnapshotToExistingView(): void {
    if (!this.view || !this.snapshotReady) return;
    const length = this.view.state.doc.length;
    if (length > 0 || this.snapshotContent.length > 0) {
      this.view.dispatch({
        changes: { from: 0, to: length, insert: this.snapshotContent },
        annotations: REMOTE.of(true),
      });
    }
  }

  // ------------------------------------------------------------------
  // Local editing
  // ------------------------------------------------------------------

  private onUpdate(update: { docChanged: boolean; transactions: readonly Transaction[] }): void {
    if (!update.docChanged) return;
    for (const transaction of update.transactions) {
      if (transaction.annotation(REMOTE)) continue;
      transaction.changes.iterChanges((fromA, toA, _fromB, _toB, inserted) => {
        this.sendOp(fromA, toA, inserted.toString());
      });
    }
  }

  private sendOp(from: number, to: number, insert: string): void {
    const op: EditorOpPayload = {
      clientOpId: nextOpId(),
      type: 'replace',
      from,
      to,
      insert,
    };
    this.pendingOps.set(op.clientOpId, op);
    this.room.sendEditorOp(op);
  }

  // ------------------------------------------------------------------
  // Remote synchronization
  // ------------------------------------------------------------------

  private onRemoteOp(op: EditorOpBroadcast): void {
    // Our own echoed op: acknowledge and flush anything queued.
    if (op.fromParticipantId === this.room.myParticipantId()) {
      this.pendingOps.delete(op.clientOpId);
      this.flushPendingRemote();
      return;
    }
    if (op.opSequence <= this.lastAppliedSeq) return;
    if (this.pendingOps.size > 0) {
      this.pendingRemote.push(op);
      return;
    }
    this.applyRemote(op);
  }

  private flushPendingRemote(): void {
    if (this.pendingOps.size > 0) return;
    while (this.pendingRemote.length > 0) {
      const next = this.pendingRemote.shift();
      if (next) {
        this.applyRemote(next);
      }
    }
  }

  private applyRemote(op: EditorOpBroadcast): void {
    if (op.opSequence <= this.lastAppliedSeq) return;
    const doc = this.view?.state.doc;
    if (!doc) return;
    const length = doc.length;
    const from = Math.max(0, Math.min(op.from, length));
    const to = Math.max(from, Math.min(op.to, length));

    this.view?.dispatch({
      changes: { from, to, insert: op.insert },
      annotations: REMOTE.of(true),
    });
    this.lastAppliedSeq = op.opSequence;
  }
}

function nextOpId(): string {
  if (typeof crypto !== 'undefined' && 'randomUUID' in crypto) {
    return crypto.randomUUID();
  }
  return `op-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`;
}