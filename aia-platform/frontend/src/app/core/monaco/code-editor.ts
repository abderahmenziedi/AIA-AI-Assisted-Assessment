import {
  AfterViewInit,
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  OnDestroy,
  effect,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { loadMonaco, monacoLanguageId, type MonacoApi } from './monaco-loader';
import type * as Monaco from 'monaco-editor';

/**
 * Lazy Monaco code editor with a plain-textarea fallback: the textarea is
 * shown while Monaco loads and PERMANENTLY when it cannot load (offline,
 * blocked CDN-less chunk, old browser) — a candidate must always be able to
 * write code. Both paths emit the same value/blur events, so the autosave
 * pipeline never knows the difference.
 */
@Component({
  selector: 'aia-code-editor',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="codeed" [class.codeed--ready]="monacoReady()">
      <div class="codeed__host" #host [hidden]="!monacoReady()"></div>
      @if (!monacoReady()) {
        <textarea
          class="codeed__fallback"
          [attr.aria-label]="ariaLabel()"
          [value]="value()"
          [readonly]="readOnly()"
          (input)="onFallbackInput($event)"
          (blur)="editorBlur.emit()"
          spellcheck="false"
          autocapitalize="off"
          autocomplete="off"
        ></textarea>
      }
    </div>
  `,
  styles: `
    .codeed {
      display: flex;
      flex-direction: column;
      min-height: 20rem;
      border: 1px solid var(--aia-border);
      border-radius: var(--aia-radius-md, 8px);
      overflow: hidden;
    }
    .codeed__host {
      flex: 1;
      min-height: 20rem;
    }
    .codeed__fallback {
      flex: 1;
      min-height: 20rem;
      padding: 0.75rem;
      border: 0;
      resize: vertical;
      font-family: var(--aia-font-mono, monospace);
      font-size: 0.875rem;
      line-height: 1.5;
      background: var(--aia-surface);
      color: var(--aia-text);
    }
    .codeed__fallback:focus-visible {
      outline: 2px solid var(--aia-focus, #2563eb);
      outline-offset: -2px;
    }
  `,
})
export class AiaCodeEditor implements AfterViewInit, OnDestroy {
  readonly value = input<string>('');
  readonly language = input<string>('');
  readonly readOnly = input<boolean>(false);
  readonly ariaLabel = input<string>('Code editor');

  readonly valueChange = output<string>();
  readonly editorBlur = output<void>();

  readonly monacoReady = signal(false);

  private readonly host = viewChild.required<ElementRef<HTMLElement>>('host');

  private editor: Monaco.editor.IStandaloneCodeEditor | null = null;
  private monaco: MonacoApi | null = null;
  private lastEmitted: string | null = null;
  private destroyed = false;

  constructor() {
    // External value/language updates flow into the live editor without
    // clobbering the cursor for values the editor itself just emitted.
    effect(() => {
      const next = this.value();
      const language = this.language();
      if (this.editor && this.monaco) {
        if (next !== this.lastEmitted && next !== this.editor.getValue()) {
          this.editor.setValue(next);
        }
        const model = this.editor.getModel();
        if (model) {
          this.monaco.editor.setModelLanguage(model, monacoLanguageId(language));
        }
      }
    });
  }

  ngAfterViewInit(): void {
    loadMonaco().then(
      (monaco) => {
        if (this.destroyed) {
          return;
        }
        this.monaco = monaco;
        const theme =
          document.documentElement.getAttribute('data-theme') === 'dark' ? 'vs-dark' : 'vs';
        this.editor = monaco.editor.create(this.host().nativeElement, {
          value: this.value(),
          language: monacoLanguageId(this.language()),
          theme,
          readOnly: this.readOnly(),
          minimap: { enabled: false },
          fontSize: 14,
          lineNumbers: 'on',
          scrollBeyondLastLine: false,
          automaticLayout: true,
          wordWrap: 'on',
          padding: { top: 8, bottom: 8 },
          ariaLabel: this.ariaLabel(),
          tabSize: 4,
        });
        this.editor.onDidChangeModelContent(() => {
          const current = this.editor?.getValue() ?? '';
          this.lastEmitted = current;
          this.valueChange.emit(current);
        });
        this.editor.onDidBlurEditorWidget(() => this.editorBlur.emit());
        this.monacoReady.set(true);
      },
      () => {
        // Monaco unavailable — the textarea fallback stays active for good.
      },
    );
  }

  onFallbackInput(event: Event): void {
    const current = (event.target as HTMLTextAreaElement).value;
    this.lastEmitted = current;
    this.valueChange.emit(current);
  }

  ngOnDestroy(): void {
    this.destroyed = true;
    this.editor?.dispose();
  }
}
