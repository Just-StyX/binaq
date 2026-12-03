package runner

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"
)

const (
	maxSourceBytes = 64 * 1024  // 64 KB source limit
	maxStdinBytes  = 32 * 1024  // 32 KB stdin limit
	maxOutputBytes = 128 * 1024 // 128 KB stdout/stderr cap
	execTimeout    = 8 * time.Second
)

type Result struct {
	Stdout          string
	Stderr          string
	ExitCode        int32
	ExecutionTimeMs int64
	TimedOut        bool
}

func Execute(ctx context.Context, language, sourceCode, stdin string) Result {
	lang := strings.ToLower(strings.TrimSpace(language))

	if len(sourceCode) == 0 {
		return Result{Stderr: "Source code cannot be empty.", ExitCode: 1}
	}
	if len(sourceCode) > maxSourceBytes {
		return Result{Stderr: "Source code exceeds 64 KB limit.", ExitCode: 1}
	}
	if len(stdin) > maxStdinBytes {
		return Result{Stderr: "Standard input exceeds 32 KB limit.", ExitCode: 1}
	}

	workDir, err := os.MkdirTemp("/tmp", "binaq-run-*")
	if err != nil {
		return Result{Stderr: fmt.Sprintf("Sandbox initialization failed: %v", err), ExitCode: 1}
	}
	defer os.RemoveAll(workDir)

	var filename, shellCmd string
	switch lang {
	case "python", "py":
		filename = "main.py"
		shellCmd = "ulimit -t 5; ulimit -v 524288; ulimit -u 128; python3 -I main.py"
	case "c":
		filename = "main.c"
		shellCmd = "ulimit -t 6; ulimit -u 128; gcc -O2 main.c -lm -o main && ./main"
	case "rust", "rs":
		filename = "main.rs"
		shellCmd = "ulimit -t 8; ulimit -u 256; rustc -O main.rs -o main && ./main"
	case "go", "golang":
		filename = "main.go"
		shellCmd = "ulimit -t 8; ulimit -u 256; GOMAXPROCS=2 GOCACHE=/tmp/gocache GOPATH=/tmp/gopath go run main.go"
	case "java":
		filename = "Main.java"
		shellCmd = "ulimit -t 8; ulimit -u 256; javac Main.java && java -XX:+UseSerialGC -Xmx128m Main"
	default:
		return Result{
			Stderr:   fmt.Sprintf("Unsupported language '%s'. Supported: rust, c, java, go, python.", language),
			ExitCode: 1,
		}
	}

	srcPath := filepath.Join(workDir, filename)
	if err := os.WriteFile(srcPath, []byte(sourceCode), 0o600); err != nil {
		return Result{Stderr: fmt.Sprintf("Failed to write source file: %v", err), ExitCode: 1}
	}

	runCtx, cancel := context.WithTimeout(ctx, execTimeout)
	defer cancel()

	cmd := exec.CommandContext(runCtx, "/bin/bash", "-c", shellCmd)
	cmd.Dir = workDir
	cmd.Env = []string{
		"PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
		"HOME=" + workDir,
		"TMPDIR=" + workDir,
	}

	if stdin != "" {
		cmd.Stdin = strings.NewReader(stdin)
	}

	var stdoutBuf, stderrBuf cappedBuffer
	stdoutBuf.limit = maxOutputBytes
	stderrBuf.limit = maxOutputBytes
	cmd.Stdout = &stdoutBuf
	cmd.Stderr = &stderrBuf

	start := time.Now()
	runErr := cmd.Run()
	elapsedMs := time.Since(start).Milliseconds()

	timedOut := errors.Is(runCtx.Err(), context.DeadlineExceeded)
	exitCode := int32(0)

	if timedOut {
		exitCode = 124
		if stderrBuf.Len() == 0 {
			stderrBuf.Write([]byte("Execution timed out after 8 seconds."))
		}
	} else if runErr != nil {
		var exitErr *exec.ExitError
		if errors.As(runErr, &exitErr) {
			exitCode = int32(exitErr.ExitCode())
		} else {
			exitCode = 1
			stderrBuf.Write([]byte(runErr.Error()))
		}
	}

	return Result{
		Stdout:          stdoutBuf.String(),
		Stderr:          stderrBuf.String(),
		ExitCode:        exitCode,
		ExecutionTimeMs: elapsedMs,
		TimedOut:        timedOut,
	}
}

type cappedBuffer struct {
	buf       bytes.Buffer
	limit     int
	truncated bool
}

func (c *cappedBuffer) Write(p []byte) (int, error) {
	origLen := len(p)
	remaining := c.limit - c.buf.Len()
	if remaining > 0 {
		if len(p) > remaining {
			p = p[:remaining]
			c.truncated = true
		}
		c.buf.Write(p)
	} else {
		c.truncated = true
	}
	return origLen, nil
}

func (c *cappedBuffer) Len() int {
	return c.buf.Len()
}

func (c *cappedBuffer) String() string {
	if c.truncated {
		return c.buf.String() + "\n... [output truncated at 128 KB]"
	}
	return c.buf.String()
}
