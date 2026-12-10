<#macro emailLayout>
<!DOCTYPE html>
<html lang="${locale!'en'}">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
</head>
<body style="margin:0; font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, Inter, sans-serif; background:#f8fafc; padding:32px 16px; color:#0f172a;">
  <div style="max-width:560px; margin:0 auto; background:#ffffff; border:1px solid #e2e8f0; border-radius:16px; padding:32px; box-shadow: 0 4px 12px rgba(15, 23, 42, 0.04);">
    <p style="font-size:11px; font-weight:700; letter-spacing:0.08em; text-transform:uppercase; color:#4f46e5; margin:0 0 10px;">
      Binaq Learning Platform
    </p>

    <#nested>

    <hr style="border:none; border-top:1px solid #f1f5f9; margin:28px 0 16px;" />
    <p style="font-size:12px; line-height:1.5; color:#64748b; margin:0;">
      If you did not request this email, you can safely ignore it. Need help? Contact us at
      <a href="mailto:contact@adesua.io" style="color:#4f46e5; text-decoration:none; font-weight:600;">contact@adesua.io</a>.
    </p>
  </div>
</body>
</html>
</#macro>
