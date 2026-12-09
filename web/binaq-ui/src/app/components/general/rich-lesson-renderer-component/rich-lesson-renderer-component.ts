import { CommonModule } from '@angular/common';
import { Component, computed, inject, Input, signal } from '@angular/core';
import { DomSanitizer, SafeHtml } from '@angular/platform-browser';
import hljs from 'highlight.js';
import katex from 'katex';
import { Marked } from 'marked';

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

  private readonly md = new Marked({
    gfm: true,
    breaks: false,
    renderer: {
      code({ text, lang }: { text: string; lang?: string }): string {
        const language = (lang || '').trim().toLowerCase();
        let highlighted: string;
        try {
          if (language && hljs.getLanguage(language)) {
            highlighted = hljs.highlight(text, { language }).value;
          } else {
            highlighted = hljs.highlightAuto(text).value;
          }
        } catch {
          highlighted = text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
        }
        const badge = language
          ? `<div class="mb-2 flex items-center justify-between border-b border-slate-800 pb-1.5 text-[10px] font-bold uppercase tracking-wider text-slate-400"><span>${language}</span></div>`
          : '';
        return `<pre class="not-prose my-4 overflow-x-auto rounded-xl border border-slate-800 bg-slate-950 p-4 text-xs leading-relaxed text-slate-100 shadow-sm">${badge}<code class="hljs language-${language || 'plaintext'}">${highlighted}</code></pre>`;
      },
    },
  });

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

    // 1. Stash fenced code blocks (```...```) and inline code (`...`) so KaTeX never touches '$' inside code
    const codePlaceholders: string[] = [];
    const withoutFenced = raw.replace(/```[\s\(\S\)]*?```/g, (match) => {
      const idx = codePlaceholders.push(match) - 1;
      return `@@CODE_BLOCK_${idx}@@`;
    });

    const withoutCode = withoutFenced.replace(/`[^`\n]+`/g, (match) => {
      const idx = codePlaceholders.push(match) - 1;
      return `@@CODE_BLOCK_${idx}@@`;
    });

    // 2. Render block LaTeX $$...$$
    const withBlockMath = withoutCode.replace(/\$\$([\s\S]+?)\$\$/g, (_, tex: string) => {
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

    // 3. Render inline LaTeX $...$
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

    // 4. Restore stashed code blocks before Markdown parsing
    const restoredMarkdown = withInlineMath.replace(
      /@@CODE_BLOCK_(\d+)@@/g,
      (_, idxStr: string) => codePlaceholders[Number(idxStr)] ?? '',
    );

    // 5. Parse Markdown with syntax highlighting
    const html = this.md.parse(restoredMarkdown, { async: false }) as string;
    return this.sanitizer.bypassSecurityTrustHtml(html);
  });
}
