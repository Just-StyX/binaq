import { CommonModule } from '@angular/common';
import { Component, computed, inject, Input, signal } from '@angular/core';
import { DomSanitizer, SafeHtml } from '@angular/platform-browser';
import katex from 'katex';
import { marked } from 'marked';

export interface AttachmentDto {
  name: string;
  fileType: 'PDF' | 'IMAGE' | 'CODE' | 'OTHER' | string;
  url: string;
}

@Component({
  imports: [CommonModule],
  selector: 'binaq-rich-lesson-renderer-component',
  styleUrl: './rich-lesson-renderer-component.css',
  templateUrl: './rich-lesson-renderer-component.html',
})
export class RichLessonRendererComponent {
  private readonly sanitizer = inject(DomSanitizer);

  private readonly markdownSource = signal('');
  readonly attachments = signal<AttachmentDto[]>([]);

  @Input() set markdown(value: string | undefined) {
    this.markdownSource.set(value || '');
  }

  @Input() set files(value: AttachmentDto[] | undefined) {
    this.attachments.set(value || []);
  }

  readonly renderedHtml = computed<SafeHtml>(() => {
    const raw = this.markdownSource();
    if (!raw.trim()) {
      return this.sanitizer.bypassSecurityTrustHtml(
        '<p class="text-sm italic text-slate-400">No written notes provided for this lesson.</p>',
      );
    }

    // 1. Replace block LaTeX $$...$$ before Markdown parsing
    const withBlockMath = raw.replace(/\$\$([\s\S]+?)\$\$/g, (_, tex: string) => {
      try {
        return `<div class="my-4 overflow-x-auto py-2 text-center">${katex.renderToString(
          tex.trim(),
          {
            displayMode: true,
            throwOnError: false,
          },
        )}</div>`;
      } catch {
        return `<code>${tex}</code>`;
      }
    });

    // 2. Replace inline LaTeX $...$
    const withInlineMath = withBlockMath.replace(/\$([^\n$]+?)\$/g, (_, tex: string) => {
      try {
        return katex.renderToString(tex.trim(), {
          displayMode: false,
          throwOnError: false,
        });
      } catch {
        return `<code>${tex}</code>`;
      }
    });

    // 3. Parse Markdown (headings, fenced code blocks, links, lists, tables)
    const html = marked.parse(withInlineMath, { async: false }) as string;
    return this.sanitizer.bypassSecurityTrustHtml(html);
  });
}
