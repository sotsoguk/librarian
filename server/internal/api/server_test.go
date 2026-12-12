package api_test

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"testing"

	"uk.sotsog/aglibrarian/internal/api"
	"uk.sotsog/aglibrarian/internal/auth"
	"uk.sotsog/aglibrarian/internal/config"
	"uk.sotsog/aglibrarian/internal/db"
	"uk.sotsog/aglibrarian/internal/lookup"
	"uk.sotsog/aglibrarian/internal/media"
)

func setupTestServer(t *testing.T) *httptest.Server {
	t.Helper()
	tmp := t.TempDir()
	cfg := config.Config{
		ListenAddr:   "127.0.0.1:0",
		DataDir:      tmp,
		DBPath:       filepath.Join(tmp, "test.db"),
		CoversDir:    filepath.Join(tmp, "covers"),
		CookieSecure: false,
		SessionDays:  7,
	}
	database, err := db.Open(cfg.DBPath)
	if err != nil {
		t.Fatalf("db open: %v", err)
	}
	t.Cleanup(func() { _ = database.Close() })

	covers, err := media.NewCoverStore(cfg.CoversDir)
	if err != nil {
		t.Fatalf("cover store: %v", err)
	}

	srv := api.NewServer(cfg, auth.NewService(database, cfg.SessionDays), media.NewRepository(database, covers), lookup.NewService(), nil)
	ts := httptest.NewServer(srv.Handler())
	t.Cleanup(ts.Close)
	return ts
}

func TestEndToEndFlow(t *testing.T) {
	ts := setupTestServer(t)

	// 1. Setup status
	resp, err := http.Get(ts.URL + "/api/v1/setup/status")
	if err != nil || resp.StatusCode != http.StatusOK {
		t.Fatalf("setup status failed: %v", err)
	}
	var st struct {
		NeedsSetup bool `json:"needs_setup"`
	}
	_ = json.NewDecoder(resp.Body).Decode(&st)
	resp.Body.Close()
	if !st.NeedsSetup {
		t.Fatalf("expected needs_setup=true")
	}

	// 2. Unauthenticated access must fail
	resp, err = http.Get(ts.URL + "/api/v1/items")
	if err != nil || resp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("expected 401 on /items, got %d", resp.StatusCode)
	}
	resp.Body.Close()

	// 3. Initial admin setup
	body := `{"username":"alice","display_name":"Alice","password":"supersecretpassword"}`
	resp, err = http.Post(ts.URL+"/api/v1/setup", "application/json", bytes.NewBufferString(body))
	if err != nil || resp.StatusCode != http.StatusCreated {
		t.Fatalf("setup failed: status=%d err=%v", resp.StatusCode, err)
	}
	var setupResp struct {
		Token string `json:"token"`
	}
	_ = json.NewDecoder(resp.Body).Decode(&setupResp)
	resp.Body.Close()
	if setupResp.Token == "" {
		t.Fatalf("expected bearer token")
	}

	// 4. Create a book via Bearer token
	bookBody := `{"title":"Der Schwarm","barcode":"9783596164530","tags":["Thriller","Favorit"],"book":{"authors":["Frank Schätzing"],"isbn13":"9783596164530","published_year":2004}}`
	req, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/v1/items", bytes.NewBufferString(bookBody))
	req.Header.Set("Authorization", "Bearer "+setupResp.Token)
	req.Header.Set("Content-Type", "application/json")
	resp, err = http.DefaultClient.Do(req)
	if err != nil || resp.StatusCode != http.StatusCreated {
		t.Fatalf("create item failed: status=%d err=%v", resp.StatusCode, err)
	}
	var createResp struct {
		Item media.MediaItem `json:"item"`
	}
	_ = json.NewDecoder(resp.Body).Decode(&createResp)
	resp.Body.Close()
	if createResp.Item.Title != "Der Schwarm" || len(createResp.Item.Tags) != 2 {
		t.Fatalf("unexpected created item: %+v", createResp.Item)
	}

	// 5. FTS5 search
	req, _ = http.NewRequest(http.MethodGet, ts.URL+"/api/v1/items?q=Schätzing", nil)
	req.Header.Set("Authorization", "Bearer "+setupResp.Token)
	resp, err = http.DefaultClient.Do(req)
	if err != nil || resp.StatusCode != http.StatusOK {
		t.Fatalf("search failed: status=%d err=%v", resp.StatusCode, err)
	}
	var listResp struct {
		Items []media.MediaItem `json:"items"`
	}
	_ = json.NewDecoder(resp.Body).Decode(&listResp)
	resp.Body.Close()
	if len(listResp.Items) != 1 {
		t.Fatalf("expected 1 search result, got %d", len(listResp.Items))
	}

	// 6. Update personal reading state
	stateBody := `{"progress_status":"finished","rating":5,"personal_notes":"Spannend"}`
	req, _ = http.NewRequest(http.MethodPut, ts.URL+"/api/v1/items/"+createResp.Item.ID+"/state", bytes.NewBufferString(stateBody))
	req.Header.Set("Authorization", "Bearer "+setupResp.Token)
	req.Header.Set("Content-Type", "application/json")
	resp, err = http.DefaultClient.Do(req)
	if err != nil || resp.StatusCode != http.StatusOK {
		t.Fatalf("update state failed: status=%d err=%v", resp.StatusCode, err)
	}
	resp.Body.Close()

	// 7. Delta sync
	req, _ = http.NewRequest(http.MethodGet, ts.URL+"/api/v1/sync", nil)
	req.Header.Set("Authorization", "Bearer "+setupResp.Token)
	resp, err = http.DefaultClient.Do(req)
	if err != nil || resp.StatusCode != http.StatusOK {
		t.Fatalf("sync failed: status=%d err=%v", resp.StatusCode, err)
	}
	var syncResp media.SyncResponse
	_ = json.NewDecoder(resp.Body).Decode(&syncResp)
	resp.Body.Close()
	if len(syncResp.Items) != 1 || syncResp.Items[0].MyState == nil || syncResp.Items[0].MyState.Rating != 5 {
		t.Fatalf("unexpected sync response: %+v", syncResp)
	}
}
