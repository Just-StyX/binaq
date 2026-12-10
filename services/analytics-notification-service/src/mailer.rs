use crate::vault::ServiceSecrets;
use lettre::{
    AsyncSmtpTransport, AsyncTransport, Message, Tokio1Executor,
    message::{Mailbox, header::ContentType},
    transport::smtp::authentication::Credentials,
};

#[derive(Clone)]
pub struct Mailer {
    transport: AsyncSmtpTransport<Tokio1Executor>,
    from: Mailbox,
    public_base_url: String,
}

impl Mailer {
    pub fn from_secrets(secrets: &ServiceSecrets) -> Result<Self, Box<dyn std::error::Error>> {
        let from: Mailbox = secrets.smtp_from.parse()?;

        let transport = match (&secrets.smtp_user, &secrets.smtp_pass) {
            (Some(user), Some(pass)) => {
                let creds = Credentials::new(user.clone(), pass.clone());
                let builder = if secrets.smtp_port == 465 {
                    AsyncSmtpTransport::<Tokio1Executor>::relay(&secrets.smtp_host)?
                } else {
                    AsyncSmtpTransport::<Tokio1Executor>::starttls_relay(&secrets.smtp_host)?
                };
                builder.port(secrets.smtp_port).credentials(creds).build()
            }
            _ => AsyncSmtpTransport::<Tokio1Executor>::builder_dangerous(&secrets.smtp_host)
                .port(secrets.smtp_port)
                .build(),
        };

        let public_base_url =
            std::env::var("PUBLIC_BASE_URL").unwrap_or_else(|_| "http://localhost".into());

        Ok(Self {
            transport,
            from,
            public_base_url,
        })
    }

    pub async fn send_notification_email(
        &self,
        to_email: &str,
        subject: &str,
        heading: &str,
        body_text: &str,
        action_path: &str,
    ) -> Result<(), String> {
        let to_mailbox: Mailbox = to_email
            .parse()
            .map_err(|e| format!("Invalid recipient email '{}': {}", to_email, e))?;

        let full_link = if action_path.starts_with("http") {
            action_path.to_string()
        } else {
            format!(
                "{}{}",
                self.public_base_url.trim_end_matches('/'),
                action_path
            )
        };

        let html = format!(
            r#"<!DOCTYPE html>
<html>
<body style="font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; background:#f8fafc; padding:24px; color:#0f172a;">
  <div style="max-width:560px; margin:0 auto; background:#ffffff; border:1px solid #e2e8f0; border-radius:16px; padding:28px;">
    <p style="font-size:11px; font-weight:700; letter-spacing:0.08em; text-transform:uppercase; color:#4f46e5; margin:0 0 8px;">Binaq Learning Platform</p>
    <h1 style="font-size:20px; margin:0 0 12px; color:#0f172a;">{heading}</h1>
    <p style="font-size:14px; line-height:1.6; color:#334155; margin:0 0 24px;">{body_text}</p>
    <a href="{full_link}" style="display:inline-block; background:#4f46e5; color:#ffffff; text-decoration:none; font-size:13px; font-weight:600; padding:10px 18px; border-radius:8px;">Open in Binaq &rarr;</a>
  </div>
</body>
</html>"#
        );

        let email = Message::builder()
            .from(self.from.clone())
            .to(to_mailbox)
            .subject(subject)
            .header(ContentType::TEXT_HTML)
            .body(html)
            .map_err(|e| e.to_string())?;

        self.transport
            .send(email)
            .await
            .map_err(|e| format!("SMTP send error: {}", e))?;

        Ok(())
    }
}
