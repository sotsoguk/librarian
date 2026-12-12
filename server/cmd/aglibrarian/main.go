package main

import (
	"context"
	"log"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"

	"uk.sotsog/aglibrarian/internal/api"
	"uk.sotsog/aglibrarian/internal/auth"
	"uk.sotsog/aglibrarian/internal/config"
	"uk.sotsog/aglibrarian/internal/db"
	"uk.sotsog/aglibrarian/internal/lookup"
	"uk.sotsog/aglibrarian/internal/media"
	"uk.sotsog/aglibrarian/webdist"
)

func main() {
	cfg := config.Load()

	database, err := db.Open(cfg.DBPath)
	if err != nil {
		log.Fatalf("database init failed: %v", err)
	}
	defer database.Close()

	covers, err := media.NewCoverStore(cfg.CoversDir)
	if err != nil {
		log.Fatalf("cover store init failed: %v", err)
	}

	authSvc := auth.NewService(database, cfg.SessionDays)
	repo := media.NewRepository(database, covers)
	if err := repo.BackfillAuthors(context.Background()); err != nil {
		log.Printf("author backfill warning: %v", err)
	}
	lookupSvc := lookup.NewService()

	srv := api.NewServer(cfg, authSvc, repo, lookupSvc, webdist.Assets)

	httpSrv := &http.Server{
		Addr:              cfg.ListenAddr,
		Handler:           srv.Handler(),
		ReadHeaderTimeout: 10 * time.Second,
		ReadTimeout:       30 * time.Second,
		WriteTimeout:      30 * time.Second,
		IdleTimeout:       60 * time.Second,
	}

	go func() {
		log.Printf("agLibrarian listening on %s (data dir: %s)", cfg.ListenAddr, cfg.DataDir)
		if err := httpSrv.ListenAndServe(); err != nil && err != http.ErrServerClosed {
			log.Fatalf("server failed: %v", err)
		}
	}()

	stop := make(chan os.Signal, 1)
	signal.Notify(stop, syscall.SIGINT, syscall.SIGTERM)
	<-stop

	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	_ = httpSrv.Shutdown(ctx)
	log.Println("agLibrarian stopped cleanly")
}
