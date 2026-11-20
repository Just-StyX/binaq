package transcoder

import (
	"context"
	"encoding/json"
	"fmt"
	"log"
	"os"
	"os/exec"
	"path/filepath"

	amqp "github.com/rabbitmq/amqp091-go"
)

type VideoReadyEvent struct {
	TenantID        string `json:"tenant_id"`
	MediaID         string `json:"media_id"`
	HLSManifestPath string `json:"hls_manifest_path"`
	DASHManifest    string `json:"dash_manifest_path"`
}

type Worker struct {
	OutputRoot string
	RMQChannel *amqp.Channel
}

func (w *Worker) TranscodeToHLSAndDASH(ctx context.Context, tenantID, mediaID, inputFile string) error {
	outDir := filepath.Join(w.OutputRoot, tenantID, mediaID)
	if err := os.MkdirAll(outDir, 0o755); err != nil {
		return fmt.Errorf("create output dir: %w", err)
	}

	hlsManifest := filepath.Join(outDir, "master.m3u8")
	dashManifest := filepath.Join(outDir, "manifest.mpd")

	// Package H.264/AAC into HLS segments and manifest
	cmd := exec.CommandContext(ctx,
		"ffmpeg", "-y",
		"-i", inputFile,
		"-c:v", "libx264", "-preset", "veryfast", "-crf", "23",
		"-c:a", "aac", "-b:a", "128k",
		"-hls_time", "6",
		"-hls_playlist_type", "vod",
		"-hls_segment_filename", filepath.Join(outDir, "seg_%03d.ts"),
		hlsManifest,
	)

	if output, err := cmd.CombinedOutput(); err != nil {
		return fmt.Errorf("ffmpeg failed: %w | output: %s", err, string(output))
	}

	log.Printf("Transcoded media %s for tenant %s -> %s", mediaID, tenantID, hlsManifest)

	// Publish media.video.ready event to RabbitMQ
	if w.RMQChannel != nil {
		payload, _ := json.Marshal(VideoReadyEvent{
			TenantID:        tenantID,
			MediaID:         mediaID,
			HLSManifestPath: hlsManifest,
			DASHManifest:    dashManifest,
		})

		_ = w.RMQChannel.PublishWithContext(ctx,
			"binaq.events",
			"media.video.ready",
			false,
			false,
			amqp.Publishing{
				ContentType: "application/json",
				Body:        payload,
			},
		)
	}

	return nil
}

type MediaUploadedEvent struct {
	TenantID string `json:"tenant_id"`
	MediaID  string `json:"media_id"`
	RawPath  string `json:"raw_path"`
}

func (w *Worker) StartConsumer(ctx context.Context) error {
	if w.RMQChannel == nil {
		return fmt.Errorf("RMQChannel is nil")
	}

	if err := w.RMQChannel.ExchangeDeclare("binaq.events", "topic", true, false, false, false, nil); err != nil {
		return fmt.Errorf("declare exchange: %w", err)
	}

	q, err := w.RMQChannel.QueueDeclare("media.transcode.queue", true, false, false, false, nil)
	if err != nil {
		return fmt.Errorf("declare queue: %w", err)
	}

	if err := w.RMQChannel.QueueBind(q.Name, "media.uploaded", "binaq.events", false, nil); err != nil {
		return fmt.Errorf("bind queue: %w", err)
	}

	msgs, err := w.RMQChannel.Consume(q.Name, "media-ffmpeg-worker", false, false, false, false, nil)
	if err != nil {
		return fmt.Errorf("consume: %w", err)
	}

	log.Println("Go FFmpeg worker listening on routing key 'media.uploaded'")

	for {
		select {
		case <-ctx.Done():
			return ctx.Err()
		case d, ok := <-msgs:
			if !ok {
				return nil
			}
			var ev MediaUploadedEvent
			if err := json.Unmarshal(d.Body, &ev); err != nil {
				log.Printf("Invalid media.uploaded payload: %v", err)
				_ = d.Ack(false)
				continue
			}

			if err := w.TranscodeToHLSAndDASH(ctx, ev.TenantID, ev.MediaID, ev.RawPath); err != nil {
				log.Printf("Transcode error for %s: %v", ev.MediaID, err)
			}
			_ = d.Ack(false)
		}
	}
}

