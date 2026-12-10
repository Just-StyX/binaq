<#import "template.ftl" as layout>
<@layout.emailLayout>
  <h1 style="font-size:20px; font-weight:800; margin:0 0 12px; color:#0f172a;">
    Action Required on Your Account
  </h1>
  <p style="font-size:14px; line-height:1.6; color:#334155; margin:0 0 24px;">
    An administrator has requested that you update your <strong>Binaq</strong> account settings (${msg("requiredActions." + requiredActions[0])!""}). Click below to complete this step within ${linkExpirationFormatter(linkExpiration)}.
  </p>
  <a href="${link}" style="display:inline-block; background:#4f46e5; color:#ffffff; text-decoration:none; font-size:13px; font-weight:700; padding:11px 20px; border-radius:10px;">
    Complete Account Setup &rarr;
  </a>
</@layout.emailLayout>
