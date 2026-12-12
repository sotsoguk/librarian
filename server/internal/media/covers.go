package media

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"image"
	_ "image/jpeg"
	_ "image/png"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"time"

	"github.com/google/uuid"
)

const MaxCoverBytes = 5 * 1024 * 1024 // 5 MB

var (
	ErrUnsupportedImage = errors.New("only JPEG, PNG, and WebP images are supported")
	ErrImageTooLarge    = errors.New("image exceeds maximum size of 5 MB")
	ErrInvalidCoverPath = errors.New("invalid cover filename")
)

type CoverStore struct {
	dir        string
	httpClient *http.Client
}

func NewCoverStore(dir string) (*CoverStore, error) {
	absDir, err := filepath.Abs(dir)
	if err != nil {
		return nil, err
	}
	if err := os.MkdirAll(absDir, 0o750); err != nil {
		return nil, err
	}
	return &CoverStore{
		dir: absDir,
		httpClient: &http.Client{
			Timeout: 10 * time.Second,
		},
	}, nil
}

// SaveBytes validates image magic bytes and structure, writes a random UUID filename
// outside the web root with non-executable permissions, and returns the stored filename.
// TODO(security): Malware scanning of uploaded images is omitted for this private LAN homelab tool.
func (c *CoverStore) SaveBytes(data []byte) (string, error) {
	if len(data) == 0 {
		return "", ErrUnsupportedImage
	}
	if len(data) > MaxCoverBytes {
		return "", ErrImageTooLarge
	}

	contentType := http.DetectContentType(data)
	var ext string
	switch contentType {
	case "image/jpeg":
		ext = ".jpg"
		if _, _, err := image.DecodeConfig(bytes.NewReader(data)); err != nil {
			return "", ErrUnsupportedImage
		}
	case "image/png":
		ext = ".png"
		if _, _, err := image.DecodeConfig(bytes.NewReader(data)); err != nil {
			return "", ErrUnsupportedImage
		}
	case "image/webp":
		ext = ".webp"
		if len(data) < 12 || string(data[0:4]) != "RIFF" || string(data[8:12]) != "WEBP" {
			return "", ErrUnsupportedImage
		}
	default:
		return "", ErrUnsupportedImage
	}

	filename := uuid.NewString() + ext
	targetPath, err := c.ResolvePath(filename)
	if err != nil {
		return "", err
	}

	if err := os.WriteFile(targetPath, data, 0o640); err != nil {
		return "", fmt.Errorf("write cover: %w", err)
	}
	return filename, nil
}

// DownloadFromURL fetches a remote cover image from an allow-listed public book cover host.
func (c *CoverStore) DownloadFromURL(ctx context.Context, rawURL string) (string, error) {
	parsed, err := url.Parse(strings.TrimSpace(rawURL))
	if err != nil || (parsed.Scheme != "https" && parsed.Scheme != "http") {
		return "", errors.New("invalid cover url")
	}

	host := strings.ToLower(parsed.Hostname())
	allowed := false
	allowedSuffixes := []string{
		"books.google.com",
		"books.googleusercontent.com",
		"covers.openlibrary.org",
		"portal.dnb.de",
		"dnb.de",
	}
	for _, s := range allowedSuffixes {
		if host == s || strings.HasSuffix(host, "."+s) {
			allowed = true
			break
		}
	}
	if !allowed {
		return "", errors.New("cover host not in allow-list")
	}

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, parsed.String(), nil)
	if err != nil {
		return "", err
	}
	req.Header.Set("User-Agent", "agLibrarian/1.0")

	resp, err := c.httpClient.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return "", fmt.Errorf("cover fetch status %d", resp.StatusCode)
	}

	limited := io.LimitReader(resp.Body, MaxCoverBytes+1)
	data, err := io.ReadAll(limited)
	if err != nil {
		return "", err
	}
	return c.SaveBytes(data)
}

// ResolvePath strictly confines access to the covers directory.
func (c *CoverStore) ResolvePath(filename string) (string, error) {
	base := filepath.Base(filename)
	if base == "" || base == "." || base == ".." || base != filename {
		return "", ErrInvalidCoverPath
	}
	if strings.ContainsAny(base, `/\`) {
		return "", ErrInvalidCoverPath
	}
	joined := filepath.Join(c.dir, base)
	resolved, err := filepath.Abs(joined)
	if err != nil {
		return "", ErrInvalidCoverPath
	}
	prefix := c.dir + string(filepath.Separator)
	if !strings.HasPrefix(resolved, prefix) {
		return "", ErrInvalidCoverPath
	}
	return resolved, nil
}

func (c *CoverStore) Delete(filename string) {
	if filename == "" {
		return
	}
	path, err := c.ResolvePath(filename)
	if err != nil {
		return
	}
	_ = os.Remove(path)
}
