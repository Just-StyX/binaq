fn main() -> Result<(), Box<dyn std::error::Error>> {
    tonic_prost_build::configure()
        .build_server(true)
        .build_client(false)
        .compile_protos(
            &[
                "../../proto/common.proto",
                "../../proto/analytics/v1/analytics_notifications.proto",
            ],
            &["../../proto"],
        )?;
    Ok(())
}
