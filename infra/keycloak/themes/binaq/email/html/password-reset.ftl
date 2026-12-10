<#import "template.ftl" as layout>
<@layout.emailLayout>
  <h1 style="font-size:20px; font-weight:800; margin:0 0 12px; color:#0f172a;">
    Reset Your Password
  </h1>
  <p style="font-size:14px; line-height:1.6; color:#334155; margin:0 0 24px;">
    Someone requested a password reset for your <strong>Binaq</strong> account. Click the button below to choose a new password. This link expires in ${linkExpirationFormatter(linkExpiration)}.
  </p>
  <a href="${link}" style="display:inline-block; background:#4f46e5; color:#ffffff; text-decoration:none; font-size:13px; font-weight:700; padding:11px 20px; border-radius:10px;">
    Reset Password &rarr;
  </a>
</@layout.emailLayout>
