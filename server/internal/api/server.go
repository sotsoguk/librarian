package api

import (
	"context"
	"crypto/rand"
	"crypto/subtle"
	"encoding/base64"
	"encoding/csv"
	"encoding/json"
	"errors"
	"io"
	"io/fs"
	"log"
	"mime"
	"net/http"
	"os"
	"path"
	"path/filepath"
	"strconv"
	"strings"
	"time"

	"uk.sotsog/aglibrarian/internal/auth"
	"uk.sotsog/aglibrarian/internal/config"
	"uk.sotsog/aglibrarian/internal/lookup"
	"uk.sotsog/aglibrarian/internal/media"
)

type ctxKey string

const (
	ctxUserKey     ctxKey = "user"
	ctxAuthModeKey ctxKey = "auth_mode"
)

type Server struct {
	cfg         config.Config
	authSvc     *auth.Service
	repo        *media.Repository
	lookupSvc   *lookup.Service
	webFS       fs.FS
	apiLimiter  *RateLimiter
	authLimiter *RateLimiter
	mux         *http.ServeMux
}

func NewServer(cfg config.Config, authSvc *auth.Service, repo *media.Repository, lookupSvc *lookup.Service, webFS fs.FS) *Server {
	s := &Server{
		cfg:         cfg,
		authSvc:     authSvc,
		repo:        repo,
		lookupSvc:   lookupSvc,
		webFS:       webFS,
		apiLimiter:  NewRateLimiter(300, 60),
		authLimiter: NewRateLimiter(20, 10),
		mux:         http.NewServeMux(),
	}
	s.registerRoutes()
	return s
}

func (s *Server) sessionCookieName() string {
	if s.cfg.CookieSecure {
		return "__Host-aglibrarian_session"
	}
	return "aglibrarian_session"
}

func (s *Server) csrfCookieName() string {
	if s.cfg.CookieSecure {
		return "__Host-aglibrarian_csrf"
	}
	return "aglibrarian_csrf"
}

func (s *Server) Handler() http.Handler {
	return s.securityMiddleware(s.mux)
}

func (s *Server) registerRoutes() {
	// Health
	s.mux.HandleFunc("GET /api/v1/health", s.handleHealth)

	// Public auth/setup routes (rate-limited)
	s.mux.HandleFunc("GET /api/v1/setup/status", s.withRateLimit(s.apiLimiter, s.handleSetupStatus))
	s.mux.HandleFunc("POST /api/v1/setup", s.withRateLimit(s.authLimiter, s.handleSetup))
	s.mux.HandleFunc("POST /api/v1/auth/login", s.withRateLimit(s.authLimiter, s.handleLogin))

	// Authenticated routes
	s.mux.HandleFunc("POST /api/v1/auth/logout", s.withAuth(s.handleLogout))
	s.mux.HandleFunc("GET /api/v1/auth/me", s.withAuth(s.handleMe))

	s.mux.HandleFunc("GET /api/v1/users", s.withAuth(s.handleListUsers))
	s.mux.HandleFunc("POST /api/v1/users", s.withAuth(s.handleCreateUser))
	s.mux.HandleFunc("DELETE /api/v1/users/{id}", s.withAuth(s.handleDeleteUser))

	s.mux.HandleFunc("GET /api/v1/items", s.withAuth(s.handleListItems))
	s.mux.HandleFunc("POST /api/v1/items", s.withAuth(s.handleCreateItem))
	s.mux.HandleFunc("POST /api/v1/items/bulk", s.withAuth(s.handleBulkUpdateItems))
	s.mux.HandleFunc("GET /api/v1/items/{id}", s.withAuth(s.handleGetItem))
	s.mux.HandleFunc("PATCH /api/v1/items/{id}", s.withAuth(s.handleUpdateItem))
	s.mux.HandleFunc("DELETE /api/v1/items/{id}", s.withAuth(s.handleDeleteItem))
	s.mux.HandleFunc("PUT /api/v1/items/{id}/state", s.withAuth(s.handleUpsertState))
	s.mux.HandleFunc("POST /api/v1/items/{id}/cover", s.withAuth(s.handleUploadCover))
	s.mux.HandleFunc("POST /api/v1/items/{id}/cover/fetch", s.withAuth(s.handleFetchCover))

	s.mux.HandleFunc("GET /api/v1/covers/{filename}", s.withAuth(s.handleServeCover))
	s.mux.HandleFunc("GET /api/v1/lookup/isbn/{isbn}", s.withAuth(s.handleLookupISBN))
	s.mux.HandleFunc("GET /api/v1/sync", s.withAuth(s.handleSync))

	s.mux.HandleFunc("GET /api/v1/locations", s.withAuth(s.handleListLocations))
	s.mux.HandleFunc("POST /api/v1/locations", s.withAuth(s.handleCreateLocation))
	s.mux.HandleFunc("PATCH /api/v1/locations/{id}", s.withAuth(s.handleUpdateLocation))
	s.mux.HandleFunc("DELETE /api/v1/locations/{id}", s.withAuth(s.handleDeleteLocation))

	s.mux.HandleFunc("GET /api/v1/authors", s.withAuth(s.handleListAuthors))
	s.mux.HandleFunc("POST /api/v1/authors", s.withAuth(s.handleCreateAuthor))
	s.mux.HandleFunc("PATCH /api/v1/authors/{id}", s.withAuth(s.handleUpdateAuthor))
	s.mux.HandleFunc("DELETE /api/v1/authors/{id}", s.withAuth(s.handleDeleteAuthor))

	s.mux.HandleFunc("GET /api/v1/tags", s.withAuth(s.handleListTags))
	s.mux.HandleFunc("POST /api/v1/tags", s.withAuth(s.handleCreateTag))
	s.mux.HandleFunc("PATCH /api/v1/tags/{id}", s.withAuth(s.handleUpdateTag))
	s.mux.HandleFunc("DELETE /api/v1/tags/{id}", s.withAuth(s.handleDeleteTag))
	s.mux.HandleFunc("GET /api/v1/export/json", s.withAuth(s.handleExportJSON))
	s.mux.HandleFunc("GET /api/v1/export/csv", s.withAuth(s.handleExportCSV))

	// Frontend SPA
	s.mux.HandleFunc("/", s.handleSPA)
}

func (s *Server) securityMiddleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.Method {
		case http.MethodGet, http.MethodPost, http.MethodPut, http.MethodPatch, http.MethodDelete, http.MethodHead, http.MethodOptions:
		default:
			writeError(w, http.StatusMethodNotAllowed, "method not allowed")
			return
		}

		// Strict CORS (only explicitly configured origins, never wildcard)
		if origin := r.Header.Get("Origin"); origin != "" && s.isAllowedOrigin(origin) {
			w.Header().Set("Access-Control-Allow-Origin", origin)
			w.Header().Set("Vary", "Origin")
			w.Header().Set("Access-Control-Allow-Credentials", "true")
			w.Header().Set("Access-Control-Allow-Headers", "Content-Type, Authorization, X-CSRF-Token")
			w.Header().Set("Access-Control-Allow-Methods", "GET, POST, PUT, PATCH, DELETE, OPTIONS")
			if r.Method == http.MethodOptions {
				w.WriteHeader(http.StatusNoContent)
				return
			}
		}

		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("X-Frame-Options", "DENY")
		w.Header().Set("Referrer-Policy", "same-origin")
		w.Header().Set("Permissions-Policy", "camera=(), microphone=(), geolocation=()")
		w.Header().Set("Content-Security-Policy",
			"default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data: blob: https://books.google.com https://books.googleusercontent.com https://covers.openlibrary.org https://portal.dnb.de; font-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'self'")

		if strings.HasPrefix(r.URL.Path, "/api/") {
			w.Header().Set("Cache-Control", "no-store")
		}

		next.ServeHTTP(w, r)
	})
}

func (s *Server) isAllowedOrigin(origin string) bool {
	for _, allowed := range s.cfg.AllowedOrigins {
		if allowed == origin {
			return true
		}
	}
	return false
}

func (s *Server) withRateLimit(limiter *RateLimiter, next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if !limiter.Allow(clientIP(r)) {
			writeError(w, http.StatusTooManyRequests, "rate limit exceeded")
			return
		}
		next(w, r)
	}
}

func (s *Server) withAuth(next http.HandlerFunc) http.HandlerFunc {
	return s.withRateLimit(s.apiLimiter, func(w http.ResponseWriter, r *http.Request) {
		var rawToken string
		authMode := ""

		if authz := r.Header.Get("Authorization"); strings.HasPrefix(authz, "Bearer ") {
			rawToken = strings.TrimSpace(strings.TrimPrefix(authz, "Bearer "))
			authMode = "bearer"
		} else if c, err := r.Cookie(s.sessionCookieName()); err == nil && c.Value != "" {
			rawToken = c.Value
			authMode = "cookie"
		}

		if rawToken == "" {
			writeError(w, http.StatusUnauthorized, "authentication required")
			return
		}

		// Double-submit CSRF verification for cookie-authenticated mutating requests
		if authMode == "cookie" && isMutatingMethod(r.Method) {
			if !s.verifyCSRF(r) {
				writeError(w, http.StatusForbidden, "invalid CSRF token")
				return
			}
		}

		user, err := s.authSvc.AuthenticateToken(r.Context(), rawToken)
		if err != nil {
			writeError(w, http.StatusUnauthorized, "invalid or expired session")
			return
		}

		ctx := context.WithValue(r.Context(), ctxUserKey, user)
		ctx = context.WithValue(ctx, ctxAuthModeKey, authMode)
		next(w, r.WithContext(ctx))
	})
}

func isMutatingMethod(m string) bool {
	return m == http.MethodPost || m == http.MethodPut || m == http.MethodPatch || m == http.MethodDelete
}

func (s *Server) ensureCSRFCookie(w http.ResponseWriter, r *http.Request) string {
	if c, err := r.Cookie(s.csrfCookieName()); err == nil && len(c.Value) >= 24 {
		return c.Value
	}
	buf := make([]byte, 24)
	_, _ = rand.Read(buf)
	token := base64.RawURLEncoding.EncodeToString(buf)
	http.SetCookie(w, &http.Cookie{
		Name:     s.csrfCookieName(),
		Value:    token,
		Path:     "/",
		HttpOnly: false, // readable by SPA for double-submit header
		Secure:   s.cfg.CookieSecure,
		SameSite: http.SameSiteLaxMode,
		MaxAge:   s.cfg.SessionDays * 24 * 3600,
	})
	return token
}

func (s *Server) verifyCSRF(r *http.Request) bool {
	c, err := r.Cookie(s.csrfCookieName())
	if err != nil || c.Value == "" {
		return false
	}
	hdr := r.Header.Get("X-CSRF-Token")
	if hdr == "" {
		return false
	}
	return subtle.ConstantTimeCompare([]byte(c.Value), []byte(hdr)) == 1
}

func currentUser(r *http.Request) *auth.User {
	u, _ := r.Context().Value(ctxUserKey).(*auth.User)
	return u
}

// --- Handlers ---

func (s *Server) handleHealth(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, map[string]string{"status": "ok"})
}

func (s *Server) handleSetupStatus(w http.ResponseWriter, r *http.Request) {
	needs, err := s.authSvc.NeedsSetup(r.Context())
	if err != nil {
		log.Printf("setup status error: %v", err)
		writeError(w, http.StatusInternalServerError, "internal error")
		return
	}
	csrf := s.ensureCSRFCookie(w, r)
	writeJSON(w, http.StatusOK, map[string]any{
		"needs_setup": needs,
		"csrf_token":  csrf,
	})
}

func (s *Server) handleSetup(w http.ResponseWriter, r *http.Request) {
	// If request came from browser with CSRF cookie, enforce it
	if _, err := r.Cookie(s.csrfCookieName()); err == nil {
		if !s.verifyCSRF(r) {
			writeError(w, http.StatusForbidden, "invalid CSRF token")
			return
		}
	}

	var req struct {
		Username    string `json:"username"`
		DisplayName string `json:"display_name"`
		Password    string `json:"password"`
	}
	if err := decodeJSON(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid request body")
		return
	}

	user, err := s.authSvc.SetupInitialAdmin(r.Context(), req.Username, req.DisplayName, req.Password)
	if err != nil {
		switch {
		case errors.Is(err, auth.ErrSetupAlreadyDone):
			writeError(w, http.StatusConflict, "setup already completed")
		case errors.Is(err, auth.ErrInvalidUsername), errors.Is(err, auth.ErrWeakPassword):
			writeError(w, http.StatusBadRequest, err.Error())
		default:
			log.Printf("setup error: %v", err)
			writeError(w, http.StatusInternalServerError, "could not create admin user")
		}
		return
	}

	// Create a default shelf so the user can start immediately.
	_, _ = s.repo.CreateLocation(r.Context(), "Wohnzimmer", "Hauptregal")

	// Automatically log in after initial setup
	_, token, expiresAt, err := s.authSvc.Login(r.Context(), req.Username, req.Password, "Initial Setup")
	if err != nil {
		writeJSON(w, http.StatusCreated, map[string]any{"user": user})
		return
	}
	s.setSessionCookie(w, token, expiresAt)
	csrf := s.ensureCSRFCookie(w, r)
	writeJSON(w, http.StatusCreated, map[string]any{
		"user":       user,
		"token":      token,
		"expires_at": expiresAt.Format(time.RFC3339),
		"csrf_token": csrf,
	})
}

func (s *Server) handleLogin(w http.ResponseWriter, r *http.Request) {
	if _, err := r.Cookie(s.csrfCookieName()); err == nil && r.Header.Get("X-Client-Type") != "mobile" {
		if !s.verifyCSRF(r) {
			writeError(w, http.StatusForbidden, "invalid CSRF token")
			return
		}
	}

	var req struct {
		Username   string `json:"username"`
		Password   string `json:"password"`
		DeviceName string `json:"device_name"`
	}
	if err := decodeJSON(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid request body")
		return
	}

	user, token, expiresAt, err := s.authSvc.Login(r.Context(), req.Username, req.Password, req.DeviceName)
	if err != nil {
		if errors.Is(err, auth.ErrInvalidCredentials) {
			writeError(w, http.StatusUnauthorized, "invalid username or password")
			return
		}
		log.Printf("login error: %v", err)
		writeError(w, http.StatusInternalServerError, "login failed")
		return
	}

	resp := map[string]any{
		"user":       user,
		"expires_at": expiresAt.Format(time.RFC3339),
	}

	if r.Header.Get("X-Client-Type") == "mobile" {
		resp["token"] = token
	} else {
		s.setSessionCookie(w, token, expiresAt)
		resp["csrf_token"] = s.ensureCSRFCookie(w, r)
	}

	writeJSON(w, http.StatusOK, resp)
}

func (s *Server) setSessionCookie(w http.ResponseWriter, token string, expiresAt time.Time) {
	http.SetCookie(w, &http.Cookie{
		Name:     s.sessionCookieName(),
		Value:    token,
		Path:     "/",
		Expires:  expiresAt,
		HttpOnly: true,
		Secure:   s.cfg.CookieSecure,
		SameSite: http.SameSiteLaxMode,
	})
}

func (s *Server) handleLogout(w http.ResponseWriter, r *http.Request) {
	u := currentUser(r)
	if err := s.authSvc.LogoutAll(r.Context(), u.ID); err != nil {
		log.Printf("logout error: %v", err)
		writeError(w, http.StatusInternalServerError, "logout failed")
		return
	}
	http.SetCookie(w, &http.Cookie{
		Name:     s.sessionCookieName(),
		Value:    "",
		Path:     "/",
		MaxAge:   -1,
		HttpOnly: true,
		Secure:   s.cfg.CookieSecure,
		SameSite: http.SameSiteLaxMode,
	})
	writeJSON(w, http.StatusOK, map[string]string{"status": "logged_out"})
}

func (s *Server) handleMe(w http.ResponseWriter, r *http.Request) {
	csrf := s.ensureCSRFCookie(w, r)
	writeJSON(w, http.StatusOK, map[string]any{
		"user":       currentUser(r),
		"csrf_token": csrf,
	})
}

func (s *Server) handleListUsers(w http.ResponseWriter, r *http.Request) {
	users, err := s.authSvc.ListUsers(r.Context())
	if err != nil {
		log.Printf("list users error: %v", err)
		writeError(w, http.StatusInternalServerError, "could not load users")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"users": users})
}

func (s *Server) handleCreateUser(w http.ResponseWriter, r *http.Request) {
	if !currentUser(r).IsAdmin {
		writeError(w, http.StatusForbidden, "admin privileges required")
		return
	}
	var req struct {
		Username    string `json:"username"`
		DisplayName string `json:"display_name"`
		Password    string `json:"password"`
		IsAdmin     bool   `json:"is_admin"`
	}
	if err := decodeJSON(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid request body")
		return
	}
	u, err := s.authSvc.CreateUser(r.Context(), req.Username, req.DisplayName, req.Password, req.IsAdmin)
	if err != nil {
		switch {
		case errors.Is(err, auth.ErrUserExists):
			writeError(w, http.StatusConflict, "username already exists")
		case errors.Is(err, auth.ErrInvalidUsername), errors.Is(err, auth.ErrWeakPassword):
			writeError(w, http.StatusBadRequest, err.Error())
		default:
			log.Printf("create user error: %v", err)
			writeError(w, http.StatusInternalServerError, "could not create user")
		}
		return
	}
	writeJSON(w, http.StatusCreated, map[string]any{"user": u})
}

func (s *Server) handleDeleteUser(w http.ResponseWriter, r *http.Request) {
	me := currentUser(r)
	if !me.IsAdmin {
		writeError(w, http.StatusForbidden, "admin privileges required")
		return
	}
	targetID := r.PathValue("id")
	if targetID == "" || targetID == me.ID {
		writeError(w, http.StatusBadRequest, "cannot delete own active account")
		return
	}
	if err := s.authSvc.DeleteUser(r.Context(), targetID); err != nil {
		log.Printf("delete user error: %v", err)
		writeError(w, http.StatusInternalServerError, "could not delete user")
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"status": "deleted"})
}

func (s *Server) handleListItems(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	limit, _ := strconv.Atoi(q.Get("limit"))
	offset, _ := strconv.Atoi(q.Get("offset"))

	filter := media.ListFilter{
		Query:          q.Get("q"),
		MediaType:      q.Get("type"),
		OwnerID:        q.Get("owner_id"),
		LocationID:     q.Get("location_id"),
		Status:         q.Get("status"),
		Tag:            q.Get("tag"),
		Author:         q.Get("author"),
		ProgressStatus: q.Get("progress_status"),
		Barcode:        q.Get("barcode"),
		SortBy:         q.Get("sort"),
		Limit:          limit,
		Offset:         offset,
	}

	items, err := s.repo.ListItems(r.Context(), currentUser(r).ID, filter)
	if err != nil {
		log.Printf("list items error: %v", err)
		writeError(w, http.StatusInternalServerError, "could not load items")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"items": items})
}

func (s *Server) handleCreateItem(w http.ResponseWriter, r *http.Request) {
	var in media.CreateItemInput
	if err := decodeJSON(r, &in); err != nil {
		writeError(w, http.StatusBadRequest, "invalid request body")
		return
	}
	item, err := s.repo.CreateItem(r.Context(), currentUser(r).ID, in)
	if err != nil {
		if errors.Is(err, media.ErrInvalidInput) {
			writeError(w, http.StatusBadRequest, err.Error())
			return
		}
		log.Printf("create item error: %v", err)
		writeError(w, http.StatusInternalServerError, "could not create item")
		return
	}
	writeJSON(w, http.StatusCreated, map[string]any{"item": item})
}

func (s *Server) handleBulkUpdateItems(w http.ResponseWriter, r *http.Request) {
	var in media.BulkUpdateInput
	if err := decodeJSON(r, &in); err != nil {
		writeError(w, http.StatusBadRequest, "invalid request body")
		return
	}
	count, err := s.repo.BulkUpdateItems(r.Context(), currentUser(r).ID, in)
	if err != nil {
		if errors.Is(err, media.ErrInvalidInput) {
			writeError(w, http.StatusBadRequest, err.Error())
			return
		}
		log.Printf("bulk update error: %v", err)
		writeError(w, http.StatusInternalServerError, "could not update items")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"updated": count})
}

func (s *Server) handleGetItem(w http.ResponseWriter, r *http.Request) {
	item, err := s.repo.GetItem(r.Context(), r.PathValue("id"), currentUser(r).ID)
	if err != nil {
		if errors.Is(err, media.ErrNotFound) {
			writeError(w, http.StatusNotFound, "item not found")
			return
		}
		log.Printf("get item error: %v", err)
		writeError(w, http.StatusInternalServerError, "could not load item")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"item": item})
}

func (s *Server) handleUpdateItem(w http.ResponseWriter, r *http.Request) {
	var in media.CreateItemInput
	if err := decodeJSON(r, &in); err != nil {
		writeError(w, http.StatusBadRequest, "invalid request body")
		return
	}
	item, err := s.repo.UpdateItem(r.Context(), r.PathValue("id"), currentUser(r).ID, in)
	if err != nil {
		switch {
		case errors.Is(err, media.ErrNotFound):
			writeError(w, http.StatusNotFound, "item not found")
		case errors.Is(err, media.ErrInvalidInput):
			writeError(w, http.StatusBadRequest, err.Error())
		default:
			log.Printf("update item error: %v", err)
			writeError(w, http.StatusInternalServerError, "could not update item")
		}
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"item": item})
}

func (s *Server) handleDeleteItem(w http.ResponseWriter, r *http.Request) {
	if err := s.repo.DeleteItem(r.Context(), r.PathValue("id")); err != nil {
		if errors.Is(err, media.ErrNotFound) {
			writeError(w, http.StatusNotFound, "item not found")
			return
		}
		log.Printf("delete item error: %v", err)
		writeError(w, http.StatusInternalServerError, "could not delete item")
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"status": "deleted"})
}

func (s *Server) handleUpsertState(w http.ResponseWriter, r *http.Request) {
	var st media.UserItemState
	if err := decodeJSON(r, &st); err != nil {
		writeError(w, http.StatusBadRequest, "invalid request body")
		return
	}
	updated, err := s.repo.UpsertUserState(r.Context(), currentUser(r).ID, r.PathValue("id"), st)
	if err != nil {
		switch {
		case errors.Is(err, media.ErrNotFound):
			writeError(w, http.StatusNotFound, "item not found")
		case errors.Is(err, media.ErrInvalidInput):
			writeError(w, http.StatusBadRequest, err.Error())
		default:
			log.Printf("upsert state error: %v", err)
			writeError(w, http.StatusInternalServerError, "could not update reading state")
		}
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"state": updated})
}

func (s *Server) handleUploadCover(w http.ResponseWriter, r *http.Request) {
	itemID := r.PathValue("id")
	if _, err := s.repo.GetItem(r.Context(), itemID, currentUser(r).ID); err != nil {
		if errors.Is(err, media.ErrNotFound) {
			writeError(w, http.StatusNotFound, "item not found")
			return
		}
		writeError(w, http.StatusInternalServerError, "could not verify item")
		return
	}

	r.Body = http.MaxBytesReader(w, r.Body, media.MaxCoverBytes+65536)
	var data []byte
	var err error

	if strings.HasPrefix(r.Header.Get("Content-Type"), "multipart/form-data") {
		if err = r.ParseMultipartForm(media.MaxCoverBytes); err != nil {
			writeError(w, http.StatusBadRequest, "invalid multipart upload or file too large")
			return
		}
		file, _, ferr := r.FormFile("cover")
		if ferr != nil {
			writeError(w, http.StatusBadRequest, "missing 'cover' file field")
			return
		}
		defer file.Close()
		data, err = io.ReadAll(io.LimitReader(file, media.MaxCoverBytes+1))
	} else {
		data, err = io.ReadAll(io.LimitReader(r.Body, media.MaxCoverBytes+1))
	}
	if err != nil {
		writeError(w, http.StatusBadRequest, "could not read upload")
		return
	}

	filename, err := s.repo.Covers().SaveBytes(data)
	if err != nil {
		switch {
		case errors.Is(err, media.ErrImageTooLarge):
			writeError(w, http.StatusRequestEntityTooLarge, err.Error())
		case errors.Is(err, media.ErrUnsupportedImage):
			writeError(w, http.StatusUnsupportedMediaType, err.Error())
		default:
			log.Printf("save cover error: %v", err)
			writeError(w, http.StatusInternalServerError, "could not save cover")
		}
		return
	}

	if err := s.repo.SetCoverFilename(r.Context(), itemID, filename); err != nil {
		s.repo.Covers().Delete(filename)
		log.Printf("set cover filename error: %v", err)
		writeError(w, http.StatusInternalServerError, "could not link cover")
		return
	}

	writeJSON(w, http.StatusOK, map[string]string{
		"cover_url": "/api/v1/covers/" + filename,
	})
}

func (s *Server) handleFetchCover(w http.ResponseWriter, r *http.Request) {
	itemID := r.PathValue("id")
	item, err := s.repo.GetItem(r.Context(), itemID, currentUser(r).ID)
	if err != nil {
		if errors.Is(err, media.ErrNotFound) {
			writeError(w, http.StatusNotFound, "item not found")
			return
		}
		writeError(w, http.StatusInternalServerError, "could not load item")
		return
	}

	isbn := item.Barcode
	if isbn == "" && item.Book != nil {
		if item.Book.ISBN13 != "" {
			isbn = item.Book.ISBN13
		} else {
			isbn = item.Book.ISBN10
		}
	}
	if isbn == "" {
		writeError(w, http.StatusBadRequest, "item has no ISBN/barcode for automatic cover lookup")
		return
	}

	preferred := ""
	if res, err := s.lookupSvc.LookupISBN(r.Context(), isbn); err == nil && res != nil {
		preferred = res.CoverURL
	}

	filename, err := s.repo.Covers().FetchAutoCover(r.Context(), preferred, isbn)
	if err != nil {
		writeError(w, http.StatusNotFound, "no cover image found for this ISBN")
		return
	}
	if err := s.repo.SetCoverFilename(r.Context(), itemID, filename); err != nil {
		s.repo.Covers().Delete(filename)
		writeError(w, http.StatusInternalServerError, "could not save cover")
		return
	}

	writeJSON(w, http.StatusOK, map[string]string{
		"cover_url": "/api/v1/covers/" + filename,
	})
}

func (s *Server) handleServeCover(w http.ResponseWriter, r *http.Request) {
	filename := r.PathValue("filename")
	fullPath, err := s.repo.Covers().ResolvePath(filename)
	if err != nil {
		writeError(w, http.StatusBadRequest, "invalid filename")
		return
	}
	info, err := os.Stat(fullPath)
	if err != nil || info.IsDir() {
		writeError(w, http.StatusNotFound, "cover not found")
		return
	}

	ct := mime.TypeByExtension(filepath.Ext(fullPath))
	if ct == "" {
		ct = "application/octet-stream"
	}
	w.Header().Set("Content-Type", ct)
	w.Header().Set("Content-Disposition", `inline; filename="`+filepath.Base(fullPath)+`"`)
	w.Header().Set("Cache-Control", "private, max-age=86400")
	http.ServeFile(w, r, fullPath)
}

func (s *Server) handleLookupISBN(w http.ResponseWriter, r *http.Request) {
	rawISBN := r.PathValue("isbn")
	isbn10, isbn13, err := lookup.NormalizeISBN(rawISBN)
	if err != nil {
		writeError(w, http.StatusBadRequest, "invalid ISBN format")
		return
	}

	existing, err := s.repo.FindByBarcode(r.Context(), isbn13, currentUser(r).ID)
	if err != nil {
		log.Printf("duplicate check error: %v", err)
		existing = []media.MediaItem{}
	}
	if len(existing) == 0 && isbn10 != "" {
		if ex10, err := s.repo.FindByBarcode(r.Context(), isbn10, currentUser(r).ID); err == nil {
			existing = ex10
		}
	}

	result, err := s.lookupSvc.LookupISBN(r.Context(), isbn13)
	if err != nil {
		log.Printf("isbn lookup error: %v", err)
		result = &lookup.BookLookupResult{ISBN10: isbn10, ISBN13: isbn13, Authors: []string{}, Sources: []string{}}
	}

	writeJSON(w, http.StatusOK, map[string]any{
		"result":         result,
		"existing_items": existing,
	})
}

func (s *Server) handleSync(w http.ResponseWriter, r *http.Request) {
	since := strings.TrimSpace(r.URL.Query().Get("since"))
	if since != "" {
		if _, err := time.Parse(time.RFC3339, since); err != nil {
			writeError(w, http.StatusBadRequest, "invalid 'since' RFC3339 timestamp")
			return
		}
	}
	resp, err := s.repo.SyncSince(r.Context(), currentUser(r).ID, since)
	if err != nil {
		log.Printf("sync error: %v", err)
		writeError(w, http.StatusInternalServerError, "sync failed")
		return
	}
	writeJSON(w, http.StatusOK, resp)
}

func (s *Server) handleListLocations(w http.ResponseWriter, r *http.Request) {
	locs, err := s.repo.ListLocations(r.Context())
	if err != nil {
		log.Printf("list locations error: %v", err)
		writeError(w, http.StatusInternalServerError, "could not load locations")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"locations": locs})
}

func (s *Server) handleCreateLocation(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Name        string `json:"name"`
		Description string `json:"description"`
	}
	if err := decodeJSON(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid request body")
		return
	}
	loc, err := s.repo.CreateLocation(r.Context(), req.Name, req.Description)
	if err != nil {
		if errors.Is(err, media.ErrInvalidInput) {
			writeError(w, http.StatusBadRequest, err.Error())
			return
		}
		if strings.Contains(strings.ToLower(err.Error()), "unique") {
			writeError(w, http.StatusConflict, "location already exists")
			return
		}
		log.Printf("create location error: %v", err)
		writeError(w, http.StatusInternalServerError, "could not create location")
		return
	}
	writeJSON(w, http.StatusCreated, map[string]any{"location": loc})
}

func (s *Server) handleUpdateLocation(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Name        string `json:"name"`
		Description string `json:"description"`
	}
	if err := decodeJSON(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid request body")
		return
	}
	loc, err := s.repo.UpdateLocation(r.Context(), r.PathValue("id"), req.Name, req.Description)
	if err != nil {
		switch {
		case errors.Is(err, media.ErrNotFound):
			writeError(w, http.StatusNotFound, "location not found")
		case errors.Is(err, media.ErrInvalidInput):
			writeError(w, http.StatusBadRequest, err.Error())
		default:
			if strings.Contains(strings.ToLower(err.Error()), "unique") {
				writeError(w, http.StatusConflict, "location name already exists")
				return
			}
			log.Printf("update location error: %v", err)
			writeError(w, http.StatusInternalServerError, "could not update location")
		}
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"location": loc})
}

func (s *Server) handleDeleteLocation(w http.ResponseWriter, r *http.Request) {
	if err := s.repo.DeleteLocation(r.Context(), r.PathValue("id")); err != nil {
		log.Printf("delete location error: %v", err)
		writeError(w, http.StatusInternalServerError, "could not delete location")
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"status": "deleted"})
}

func (s *Server) handleListAuthors(w http.ResponseWriter, r *http.Request) {
	authors, err := s.repo.ListAuthors(r.Context())
	if err != nil {
		log.Printf("list authors error: %v", err)
		writeError(w, http.StatusInternalServerError, "could not load authors")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"authors": authors})
}

func (s *Server) handleCreateAuthor(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Name string `json:"name"`
	}
	if err := decodeJSON(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid request body")
		return
	}
	author, err := s.repo.CreateAuthor(r.Context(), req.Name)
	if err != nil {
		if errors.Is(err, media.ErrInvalidInput) {
			writeError(w, http.StatusBadRequest, err.Error())
			return
		}
		log.Printf("create author error: %v", err)
		writeError(w, http.StatusInternalServerError, "could not create author")
		return
	}
	writeJSON(w, http.StatusCreated, map[string]any{"author": author})
}

func (s *Server) handleUpdateAuthor(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Name string `json:"name"`
	}
	if err := decodeJSON(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid request body")
		return
	}
	author, err := s.repo.UpdateAuthor(r.Context(), r.PathValue("id"), req.Name)
	if err != nil {
		switch {
		case errors.Is(err, media.ErrNotFound):
			writeError(w, http.StatusNotFound, "author not found")
		case errors.Is(err, media.ErrInvalidInput):
			writeError(w, http.StatusBadRequest, err.Error())
		default:
			if strings.Contains(strings.ToLower(err.Error()), "unique") {
				writeError(w, http.StatusConflict, "author name already exists")
				return
			}
			log.Printf("update author error: %v", err)
			writeError(w, http.StatusInternalServerError, "could not update author")
		}
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"author": author})
}

func (s *Server) handleDeleteAuthor(w http.ResponseWriter, r *http.Request) {
	if err := s.repo.DeleteAuthor(r.Context(), r.PathValue("id")); err != nil {
		log.Printf("delete author error: %v", err)
		writeError(w, http.StatusInternalServerError, "could not delete author")
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"status": "deleted"})
}

func (s *Server) handleListTags(w http.ResponseWriter, r *http.Request) {
	tags, err := s.repo.ListTags(r.Context())
	if err != nil {
		log.Printf("list tags error: %v", err)
		writeError(w, http.StatusInternalServerError, "could not load tags")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"tags": tags})
}

func (s *Server) handleCreateTag(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Name string `json:"name"`
	}
	if err := decodeJSON(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid request body")
		return
	}
	tag, err := s.repo.CreateTag(r.Context(), req.Name)
	if err != nil {
		if errors.Is(err, media.ErrInvalidInput) {
			writeError(w, http.StatusBadRequest, err.Error())
			return
		}
		log.Printf("create tag error: %v", err)
		writeError(w, http.StatusInternalServerError, "could not create tag")
		return
	}
	writeJSON(w, http.StatusCreated, map[string]any{"tag": tag})
}

func (s *Server) handleUpdateTag(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Name string `json:"name"`
	}
	if err := decodeJSON(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid request body")
		return
	}
	tag, err := s.repo.UpdateTag(r.Context(), r.PathValue("id"), req.Name)
	if err != nil {
		switch {
		case errors.Is(err, media.ErrNotFound):
			writeError(w, http.StatusNotFound, "tag not found")
		case errors.Is(err, media.ErrInvalidInput):
			writeError(w, http.StatusBadRequest, err.Error())
		default:
			if strings.Contains(strings.ToLower(err.Error()), "unique") {
				writeError(w, http.StatusConflict, "tag name already exists")
				return
			}
			log.Printf("update tag error: %v", err)
			writeError(w, http.StatusInternalServerError, "could not update tag")
		}
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"tag": tag})
}

func (s *Server) handleDeleteTag(w http.ResponseWriter, r *http.Request) {
	if err := s.repo.DeleteTag(r.Context(), r.PathValue("id")); err != nil {
		log.Printf("delete tag error: %v", err)
		writeError(w, http.StatusInternalServerError, "could not delete tag")
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"status": "deleted"})
}

func (s *Server) handleExportJSON(w http.ResponseWriter, r *http.Request) {
	items, err := s.repo.ListItems(r.Context(), currentUser(r).ID, media.ListFilter{Limit: 10000})
	if err != nil {
		writeError(w, http.StatusInternalServerError, "export failed")
		return
	}
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Content-Disposition", `attachment; filename="aglibrarian-export.json"`)
	_ = json.NewEncoder(w).Encode(map[string]any{
		"exported_at": time.Now().UTC().Format(time.RFC3339),
		"items":       items,
	})
}

func (s *Server) handleExportCSV(w http.ResponseWriter, r *http.Request) {
	items, err := s.repo.ListItems(r.Context(), currentUser(r).ID, media.ListFilter{Limit: 10000})
	if err != nil {
		writeError(w, http.StatusInternalServerError, "export failed")
		return
	}
	w.Header().Set("Content-Type", "text/csv; charset=utf-8")
	w.Header().Set("Content-Disposition", `attachment; filename="aglibrarian-export.csv"`)
	cw := csv.NewWriter(w)
	_ = cw.Write([]string{"Title", "Subtitle", "Authors", "ISBN13", "Publisher", "Year", "Series", "Location", "Owner", "Status", "Tags"})
	for _, it := range items {
		authors, isbn13, publisher, year, series := "", "", "", "", ""
		if it.Book != nil {
			authors = strings.Join(it.Book.Authors, "; ")
			isbn13 = it.Book.ISBN13
			publisher = it.Book.Publisher
			if it.Book.PublishedYear > 0 {
				year = strconv.Itoa(it.Book.PublishedYear)
			}
			series = strings.TrimSpace(it.Book.SeriesName + " " + it.Book.SeriesIndex)
		}
		owner := it.OwnerName
		if owner == "" {
			owner = "Gemeinsam"
		}
		_ = cw.Write([]string{
			it.Title, it.Subtitle, authors, isbn13, publisher, year, series,
			it.LocationName, owner, it.Status, strings.Join(it.Tags, "; "),
		})
	}
	cw.Flush()
}

func (s *Server) handleSPA(w http.ResponseWriter, r *http.Request) {
	if strings.HasPrefix(r.URL.Path, "/api/") {
		writeError(w, http.StatusNotFound, "endpoint not found")
		return
	}
	if s.webFS == nil {
		writeError(w, http.StatusNotFound, "web ui not embedded")
		return
	}

	cleaned := strings.TrimPrefix(path.Clean("/"+r.URL.Path), "/")
	if cleaned == "" {
		cleaned = "index.html"
	}

	if f, err := s.webFS.Open(cleaned); err == nil {
		stat, statErr := f.Stat()
		_ = f.Close()
		if statErr == nil && !stat.IsDir() {
			http.FileServerFS(s.webFS).ServeHTTP(w, r)
			return
		}
	}

	// SPA fallback to index.html
	indexBytes, err := fs.ReadFile(s.webFS, "index.html")
	if err != nil {
		w.Header().Set("Content-Type", "text/plain; charset=utf-8")
		w.WriteHeader(http.StatusOK)
		_, _ = w.Write([]byte("agLibrarian API is running. Build web/ to embed the Web UI."))
		return
	}
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	_, _ = w.Write(indexBytes)
}

func decodeJSON(r *http.Request, dst any) error {
	dec := json.NewDecoder(io.LimitReader(r.Body, 1*1024*1024))
	dec.DisallowUnknownFields()
	if err := dec.Decode(dst); err != nil {
		return err
	}
	return nil
}

func writeJSON(w http.ResponseWriter, status int, payload any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(payload)
}

func writeError(w http.ResponseWriter, status int, msg string) {
	writeJSON(w, status, map[string]string{"error": msg})
}
