package config

import (
	"os"
	"path/filepath"
	"strconv"
	"strings"
)

type Config struct {
	ListenAddr     string
	DataDir        string
	DBPath         string
	CoversDir      string
	CookieSecure   bool
	SessionDays    int
	AllowedOrigins []string
}

func Load() Config {
	dataDir := getEnv("DATA_DIR", "./data")
	absDataDir, err := filepath.Abs(dataDir)
	if err == nil {
		dataDir = absDataDir
	}

	// Default listen on 127.0.0.1 for local safety; set LISTEN_ADDR=:8080 in Docker/Unraid.
	listenAddr := getEnv("LISTEN_ADDR", "127.0.0.1:8080")

	// TODO(security): CookieSecure defaults to true for HTTPS deployments.
	// On a private LAN/Tailscale HTTP-only Unraid setup without TLS termination,
	// set COOKIE_SECURE=false explicitly in the container environment.
	cookieSecure := getEnvBool("COOKIE_SECURE", true)

	sessionDays := getEnvInt("SESSION_DAYS", 30)
	if sessionDays < 1 || sessionDays > 365 {
		sessionDays = 30
	}

	var origins []string
	if raw := strings.TrimSpace(os.Getenv("ALLOWED_ORIGINS")); raw != "" {
		for _, o := range strings.Split(raw, ",") {
			trimmed := strings.TrimSpace(o)
			if trimmed != "" && trimmed != "*" {
				origins = append(origins, trimmed)
			}
		}
	}

	return Config{
		ListenAddr:     listenAddr,
		DataDir:        dataDir,
		DBPath:         filepath.Join(dataDir, "aglibrarian.db"),
		CoversDir:      filepath.Join(dataDir, "covers"),
		CookieSecure:   cookieSecure,
		SessionDays:    sessionDays,
		AllowedOrigins: origins,
	}
}

func getEnv(key, fallback string) string {
	if v := strings.TrimSpace(os.Getenv(key)); v != "" {
		return v
	}
	return fallback
}

func getEnvBool(key string, fallback bool) bool {
	v := strings.TrimSpace(strings.ToLower(os.Getenv(key)))
	if v == "" {
		return fallback
	}
	b, err := strconv.ParseBool(v)
	if err != nil {
		return fallback
	}
	return b
}

func getEnvInt(key string, fallback int) int {
	v := strings.TrimSpace(os.Getenv(key))
	if v == "" {
		return fallback
	}
	n, err := strconv.Atoi(v)
	if err != nil {
		return fallback
	}
	return n
}
