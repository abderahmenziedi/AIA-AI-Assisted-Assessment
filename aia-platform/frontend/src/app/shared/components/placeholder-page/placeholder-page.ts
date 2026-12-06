import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';

interface PlaceholderData {
  title: string;
  description: string;
  phase: string;
  link: string | null;
  linkLabel: string | null;
}

/**
 * Designed placeholder for feature areas that belong to later roadmap
 * phases. Reads title/description/phase from route data so every future
 * portal route can reserve its place without fake functionality.
 */
@Component({
  selector: 'aia-placeholder-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink],
  template: `
    <section class="placeholder">
      <div class="placeholder__panel">
        <span class="placeholder__badge">{{ data().phase }}</span>
        <h1 class="placeholder__title">{{ data().title }}</h1>
        <p class="placeholder__description">{{ data().description }}</p>
        @if (data().link; as link) {
          <a class="placeholder__link" [routerLink]="link">{{ data().linkLabel ?? 'Back' }}</a>
        }
      </div>
    </section>
  `,
  styles: `
    .placeholder {
      display: grid;
      place-items: center;
      min-height: 60vh;
      padding: var(--aia-space-6);
    }

    .placeholder__panel {
      max-width: 32rem;
      padding: var(--aia-space-8);
      background: var(--aia-surface);
      border: 1px solid var(--aia-border);
      border-radius: var(--aia-radius-lg);
      text-align: center;
    }

    .placeholder__badge {
      display: inline-block;
      padding: var(--aia-space-1) var(--aia-space-3);
      font-family: var(--aia-font-mono);
      font-size: var(--aia-text-xs);
      color: var(--aia-accent);
      background: var(--aia-accent-subtle);
      border-radius: var(--aia-radius-full);
    }

    .placeholder__title {
      margin: var(--aia-space-4) 0 var(--aia-space-2);
      font-size: var(--aia-text-xl);
      font-weight: 600;
      color: var(--aia-text);
    }

    .placeholder__description {
      margin: 0;
      font-size: var(--aia-text-sm);
      line-height: 1.6;
      color: var(--aia-text-secondary);
    }

    .placeholder__link {
      display: inline-block;
      margin-top: var(--aia-space-5);
      font-size: var(--aia-text-sm);
      font-weight: 500;
      color: var(--aia-accent);
      text-decoration: none;
    }

    .placeholder__link:hover {
      text-decoration: underline;
    }
  `,
})
export class PlaceholderPage {
  private readonly route = inject(ActivatedRoute);

  protected readonly data = computed<PlaceholderData>(() => {
    const data = this.route.snapshot.data;
    return {
      title: (data['title'] as string) ?? 'Coming soon',
      description:
        (data['description'] as string) ?? 'This area will be implemented in a later phase.',
      phase: (data['phase'] as string) ?? 'Planned',
      link: (data['link'] as string) ?? null,
      linkLabel: (data['linkLabel'] as string) ?? null,
    };
  });
}
