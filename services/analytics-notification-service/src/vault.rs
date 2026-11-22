use reqwest::Client;
use serde::Deserialize;
use std::collections::HashMap;
use std::env;

#[derive(Deserialize)]
struct VaultKvV2Response {
    data: VaultKvV2Data,
}

#[derive(Deserialize)]
struct VaultKvV2Data {
    data: HashMap<String, String>,
}

pub struct ServiceSecrets {
    pub database_url: String,
    pub rabbitmq_url: String,
    pub smtp_host: String,
    pub smtp_port: u16,
    pub smtp_from: String,
    pub smtp_user: Option<String>,
    pub smtp_pass: Option<String>,
}

async fn read_kv_secret(
    client: &Client,
    vault_addr: &str,
    vault_token: &str,
    path: &str,
) -> Result<HashMap<String, String>, Box<dyn std::error::Error>> {
    let url = format!(
        "{}/v1/secret/data/{}",
        vault_addr.trim_end_matches('/'),
        path
    );
    let resp = client
        .get(&url)
        .header("X-Vault-Token", vault_token)
        .send()
        .await?
        .error_for_status()?
        .json::<VaultKvV2Response>()
        .await?;

    Ok(resp.data.data)
}

pub async fn load_secrets(
    service_name: &str,
) -> Result<ServiceSecrets, Box<dyn std::error::Error>> {
    let vault_addr = env::var("VAULT_ADDR").unwrap_or_else(|_| "http://localhost:8200".into());
    let vault_token = env::var("VAULT_TOKEN").unwrap_or_else(|_| "binaq-dev-root-token".into());

    let client = Client::new();

    // Merge shared secrets (secret/application) with service-specific secrets (secret/<service_name>)
    let mut secrets = read_kv_secret(&client, &vault_addr, &vault_token, "application").await?;
    let service_secrets = read_kv_secret(&client, &vault_addr, &vault_token, service_name).await?;
    secrets.extend(service_secrets);

    let db_user = secrets.get("db-user").ok_or("Missing db-user in Vault")?;
    let db_pass = secrets.get("db-pass").ok_or("Missing db-pass in Vault")?;
    let db_host = secrets
        .get("db-host")
        .map(String::as_str)
        .unwrap_or("localhost");
    let db_port = secrets.get("db-port").map(String::as_str).unwrap_or("5432");
    let db_name = secrets.get("db-name").ok_or("Missing db-name in Vault")?;

    let rmq_user = secrets.get("rmq-user").ok_or("Missing rmq-user in Vault")?;
    let rmq_pass = secrets.get("rmq-pass").ok_or("Missing rmq-pass in Vault")?;
    let rmq_host = secrets
        .get("rmq-host")
        .map(String::as_str)
        .unwrap_or("localhost");
    let rmq_port = secrets
        .get("rmq-port")
        .map(String::as_str)
        .unwrap_or("5672");

        let smtp_host = secrets
        .get("smtp-host")
        .map(String::as_str)
        .unwrap_or("mailpit")
        .to_string();
    let smtp_port: u16 = secrets
        .get("smtp-port")
        .and_then(|p| p.parse().ok())
        .unwrap_or(1025);
    let smtp_from = secrets
        .get("smtp-from")
        .map(String::as_str)
        .unwrap_or("Binaq Learning <noreply@binaq.local>")
        .to_string();
    let smtp_user = secrets.get("smtp-user").filter(|s| !s.is_empty()).cloned();
    let smtp_pass = secrets.get("smtp-pass").filter(|s| !s.is_empty()).cloned();

    Ok(ServiceSecrets {
        database_url: format!(
            "postgres://{}:{}@{}:{}/{}",
            db_user, db_pass, db_host, db_port, db_name
        ),
        rabbitmq_url: format!("amqp://{}:{}@{}:{}", rmq_user, rmq_pass, rmq_host, rmq_port),
        smtp_host,
        smtp_port,
        smtp_from,
        smtp_user,
        smtp_pass,
    })

}
