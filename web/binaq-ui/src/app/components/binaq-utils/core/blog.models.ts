export interface BlogAttachmentDto {
  name: string;
  fileType: string;
  url: string;
}

export interface BlogPostDto {
  id: string;
  slug: string;
  title: string;
  summary: string;
  contentMarkdown: string;
  coverImageUrl: string;
  videoMediaId: string;
  videoUrl: string;
  attachments: BlogAttachmentDto[];
  tags: string[];
  authorId: string;
  authorName: string;
  isPublished: boolean;
  readingTimeMinutes: number;
  publishedAt: string;
  updatedAt: string;
}
