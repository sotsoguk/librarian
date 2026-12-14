package auth

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"database/sql"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"strings"
	"time"

	"github.com/google/uuid"
	"golang.org/x/crypto/argon2"
)

var (
	ErrInvalidCredentials = errors.New("invalid credentials")
	ErrWeakPassword       = errors.New("password must be between 8 and 128 characters")
	ErrInvalidUsername    = errors.New("username must be 2-32 characters (letters, numbers, _, -)")
	ErrSetupAlreadyDone   = errors.New("initial setup already completed")
	ErrUserExists         = errors.New("username already exists")
	ErrUnauthorized       = errors.New("unauthorized")
)

type User struct {
	ID          string `json:"id"`
	Username    string `json:"username"`
	DisplayName string `json:"display_name"`
	IsAdmin     bool   `json:"is_admin"`
	CreatedAt   string `json:"created_at"`
}

type Service struct {
	db          *sql.DB
	sessionDays int
}

// TODO(security): OAuth/OIDC, MFA, and leaked-password checks are intentionally
// deferred for this private LAN/Tailscale 2-user household server.
func NewService(database *sql.DB, sessionDays int) *Service {
	if sessionDays < 1 {
		sessionDays = 30
	}
	return &Service{db: database, sessionDays: sessionDays}
}

func (s *Service) NeedsSetup(ctx context.Context) (bool, error) {
	var count int
	if err := s.db.QueryRowContext(ctx, "SELECT COUNT(*) FROM users").Scan(&count); err != nil {
		return false, err
	}
	return count == 0, nil
}

func (s *Service) SetupInitialAdmin(ctx context.Context, username, displayName, password string) (*User, error) {
	needs, err := s.NeedsSetup(ctx)
	if err != nil {
		return nil, err
	}
	if !needs {
		return nil, ErrSetupAlreadyDone
	}
	return s.CreateUser(ctx, username, displayName, password, true)
}

func (s *Service) CreateUser(ctx context.Context, username, displayName, password string, isAdmin bool) (*User, error) {
	username = strings.TrimSpace(username)
	displayName = strings.TrimSpace(displayName)
	if !isValidUsername(username) {
		return nil, ErrInvalidUsername
	}
	if displayName == "" {
		displayName = username
	}
	if len(displayName) > 64 {
		displayName = displayName[:64]
	}
	if err := validatePassword(password); err != nil {
		return nil, err
	}

	hash, err := hashPassword(password)
	if err != nil {
		return nil, err
	}

	u := &User{
		ID:          uuid.NewString(),
		Username:    username,
		DisplayName: displayName,
		IsAdmin:     isAdmin,
		CreatedAt:   time.Now().UTC().Format(time.RFC3339),
	}

	adminInt := 0
	if isAdmin {
		adminInt = 1
	}

	_, err = s.db.ExecContext(ctx,
		`INSERT INTO users (id, username, display_name, password_hash, is_admin, created_at) VALUES (?, ?, ?, ?, ?, ?)`,
		u.ID, u.Username, u.DisplayName, hash, adminInt, u.CreatedAt,
	)
	if err != nil {
		if strings.Contains(strings.ToLower(err.Error()), "unique") {
			return nil, ErrUserExists
		}
		return nil, err
	}
	return u, nil
}

func (s *Service) ListUsers(ctx context.Context) ([]User, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT id, username, display_name, is_admin, created_at FROM users ORDER BY created_at ASC`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	users := make([]User, 0)
	for rows.Next() {
		var u User
		var isAdmin int
		if err := rows.Scan(&u.ID, &u.Username, &u.DisplayName, &isAdmin, &u.CreatedAt); err != nil {
			return nil, err
		}
		u.IsAdmin = isAdmin == 1
		users = append(users, u)
	}
	return users, rows.Err()
}

func (s *Service) Login(ctx context.Context, username, password, deviceName string) (*User, string, time.Time, error) {
	username = strings.TrimSpace(username)
	var u User
	var isAdmin int
	var storedHash string

	err := s.db.QueryRowContext(ctx,
		`SELECT id, username, display_name, password_hash, is_admin, created_at FROM users WHERE username = ? COLLATE NOCASE`,
		username,
	).Scan(&u.ID, &u.Username, &u.DisplayName, &storedHash, &isAdmin, &u.CreatedAt)
	if err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			// Perform dummy work to reduce timing side channel.
			_ = verifyPassword(password, "$argon2id$v=19$m=65536,t=3,p=2$AAAAAAAAAAAAAAAAAAAAAA$AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA")
			return nil, "", time.Time{}, ErrInvalidCredentials
		}
		return nil, "", time.Time{}, err
	}
	u.IsAdmin = isAdmin == 1

	if !verifyPassword(password, storedHash) {
		return nil, "", time.Time{}, ErrInvalidCredentials
	}

	rawToken, tokenHash, err := generateToken()
	if err != nil {
		return nil, "", time.Time{}, err
	}

	now := time.Now().UTC()
	expiresAt := now.Add(time.Duration(s.sessionDays) * 24 * time.Hour)
	deviceName = strings.TrimSpace(deviceName)
	if len(deviceName) > 80 {
		deviceName = deviceName[:80]
	}

	_, err = s.db.ExecContext(ctx,
		`INSERT INTO sessions (id, user_id, token_hash, device_name, expires_at, created_at) VALUES (?, ?, ?, ?, ?, ?)`,
		uuid.NewString(), u.ID, tokenHash, deviceName, expiresAt.Format(time.RFC3339), now.Format(time.RFC3339),
	)
	if err != nil {
		return nil, "", time.Time{}, err
	}

	return &u, rawToken, expiresAt, nil
}

func (s *Service) AuthenticateToken(ctx context.Context, rawToken string) (*User, error) {
	if rawToken == "" {
		return nil, ErrUnauthorized
	}
	tokenHash := hashToken(rawToken)
	var u User
	var isAdmin int
	var expiresStr string

	err := s.db.QueryRowContext(ctx, `
		SELECT u.id, u.username, u.display_name, u.is_admin, u.created_at, s.expires_at
		FROM sessions s
		JOIN users u ON u.id = s.user_id
		WHERE s.token_hash = ?
	`, tokenHash).Scan(&u.ID, &u.Username, &u.DisplayName, &isAdmin, &u.CreatedAt, &expiresStr)
	if err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return nil, ErrUnauthorized
		}
		return nil, err
	}

	expiresAt, err := time.Parse(time.RFC3339, expiresStr)
	if err != nil || time.Now().UTC().After(expiresAt) {
		_, _ = s.db.ExecContext(ctx, `DELETE FROM sessions WHERE token_hash = ?`, tokenHash)
		return nil, ErrUnauthorized
	}

	u.IsAdmin = isAdmin == 1
	return &u, nil
}

// LogoutAll invalidates all sessions for the given user as required by session hygiene.
func (s *Service) LogoutAll(ctx context.Context, userID string) error {
	_, err := s.db.ExecContext(ctx, `DELETE FROM sessions WHERE user_id = ?`, userID)
	return err
}

func (s *Service) DeleteUser(ctx context.Context, userID string) error {
	// ON DELETE CASCADE also removes sessions, but explicitly purge first.
	if _, err := s.db.ExecContext(ctx, `DELETE FROM sessions WHERE user_id = ?`, userID); err != nil {
		return err
	}
	_, err := s.db.ExecContext(ctx, `DELETE FROM users WHERE id = ?`, userID)
	return err
}

func validatePassword(pw string) error {
	if len(pw) < 8 || len(pw) > 128 {
		return ErrWeakPassword
	}
	return nil
}

func isValidUsername(u string) bool {
	if len(u) < 2 || len(u) > 32 {
		return false
	}
	for _, r := range u {
		if !((r >= 'a' && r <= 'z') || (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9') || r == '_' || r == '-') {
			return false
		}
	}
	return true
}

const (
	argonTime    = 3
	argonMemory  = 64 * 1024
	argonThreads = 2
	argonKeyLen  = 32
)

func hashPassword(password string) (string, error) {
	salt := make([]byte, 16)
	if _, err := rand.Read(salt); err != nil {
		return "", err
	}
	hash := argon2.IDKey([]byte(password), salt, argonTime, argonMemory, argonThreads, argonKeyLen)
	return fmt.Sprintf("$argon2id$v=%d$m=%d,t=%d,p=%d$%s$%s",
		argon2.Version, argonMemory, argonTime, argonThreads,
		base64.RawStdEncoding.EncodeToString(salt),
		base64.RawStdEncoding.EncodeToString(hash),
	), nil
}

func verifyPassword(password, encoded string) bool {
	parts := strings.Split(encoded, "$")
	if len(parts) != 6 || parts[1] != "argon2id" {
		return false
	}
	var memory, iterations uint32
	var threads uint8
	if _, err := fmt.Sscanf(parts[3], "m=%d,t=%d,p=%d", &memory, &iterations, &threads); err != nil {
		return false
	}
	salt, err := base64.RawStdEncoding.DecodeString(parts[4])
	if err != nil {
		return false
	}
	expected, err := base64.RawStdEncoding.DecodeString(parts[5])
	if err != nil {
		return false
	}
	actual := argon2.IDKey([]byte(password), salt, iterations, memory, threads, uint32(len(expected)))
	return subtle.ConstantTimeCompare(actual, expected) == 1
}

func generateToken() (string, string, error) {
	buf := make([]byte, 32)
	if _, err := rand.Read(buf); err != nil {
		return "", "", err
	}
	raw := base64.RawURLEncoding.EncodeToString(buf)
	return raw, hashToken(raw), nil
}

func hashToken(raw string) string {
	sum := sha256.Sum256([]byte(raw))
	return hex.EncodeToString(sum[:])
}
