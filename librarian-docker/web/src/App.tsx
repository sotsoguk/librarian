import { FormEvent, KeyboardEvent, useEffect, useMemo, useState } from 'react';
import { api } from './api';
import type {
  Author,
  BookDetails,
  BulkUpdatePayload,
  CreateItemPayload,
  Location,
  MediaItem,
  Tag,
  User,
  UserItemState,
} from './types';

type AccentKey = 'amber' | 'indigo' | 'emerald' | 'rose' | 'violet' | 'teal';

const ACCENT_OPTIONS: { key: AccentKey; label: string }[] = [
  { key: 'amber', label: 'Bernstein' },
  { key: 'indigo', label: 'Indigo' },
  { key: 'emerald', label: 'Smaragd' },
  { key: 'rose', label: 'Rubin' },
  { key: 'violet', label: 'Violett' },
  { key: 'teal', label: 'Ozean' },
];

const emptyBook = (): BookDetails => ({
  authors: [],
  isbn10: '',
  isbn13: '',
  publisher: '',
  published_year: 0,
  page_count: 0,
  language: 'de',
  series_name: '',
  series_index: '',
  description: '',
  genre: '',
});

const STATUS_LABELS: Record<string, string> = {
  owned: 'Im Besitz',
  wishlist: 'Wunschliste',
  lent: 'Verliehen',
  sold: 'Verkauft',
};

const PROGRESS_LABELS: Record<string, string> = {
  unread: 'Ungelesen',
  reading: 'Lese ich gerade',
  finished: 'Gelesen',
  abandoned: 'Abgebrochen',
};

function readSavedAccent(): AccentKey {
  const saved = window.localStorage.getItem('librarian_accent') as AccentKey | null;
  if (saved && ACCENT_OPTIONS.some((a) => a.key === saved)) return saved;
  return 'amber';
}

export default function App() {
  const [accent, setAccent] = useState<AccentKey>(readSavedAccent);
  const [loading, setLoading] = useState(true);
  const [needsSetup, setNeedsSetup] = useState(false);
  const [user, setUser] = useState<User | null>(null);
  const [users, setUsers] = useState<User[]>([]);
  const [locations, setLocations] = useState<Location[]>([]);
  const [authors, setAuthors] = useState<Author[]>([]);
  const [tags, setTags] = useState<Tag[]>([]);
  const [items, setItems] = useState<MediaItem[]>([]);

  // Filters
  const [search, setSearch] = useState('');
  const [ownerFilter, setOwnerFilter] = useState('');
  const [locationFilter, setLocationFilter] = useState('');
  const [authorFilter, setAuthorFilter] = useState('');
  const [tagFilter, setTagFilter] = useState('');
  const [statusFilter, setStatusFilter] = useState('');
  const [progressFilter, setProgressFilter] = useState('');
  const [viewMode, setViewMode] = useState<'grid' | 'compact' | 'list'>('grid');

  // Sidebar UX
  const [mobileSidebarOpen, setMobileSidebarOpen] = useState(false);
  const [authorQuickSearch, setAuthorQuickSearch] = useState('');
  const [openGroups, setOpenGroups] = useState<Record<string, boolean>>({
    locations: true,
    authors: true,
    owners: true,
    status: false,
    progress: false,
    tags: true,
  });

  // Multi-select for List View
  const [selectedIds, setSelectedIds] = useState<string[]>([]);
  const [showBulkModal, setShowBulkModal] = useState(false);

  // Modals
  const [showAdd, setShowAdd] = useState(false);
  const [selectedItem, setSelectedItem] = useState<MediaItem | null>(null);
  const [showSettings, setShowSettings] = useState(false);

  useEffect(() => {
    document.documentElement.setAttribute('data-accent', accent);
    window.localStorage.setItem('librarian_accent', accent);
  }, [accent]);

  useEffect(() => {
    (async () => {
      try {
        const st = await api.getSetupStatus();
        setNeedsSetup(st.needs_setup);
        if (!st.needs_setup) {
          const me = await api.getMe();
          setUser(me);
        }
      } finally {
        setLoading(false);
      }
    })();
  }, []);

  const loadMetadata = async () => {
    const [u, l, a, t] = await Promise.all([
      api.listUsers(),
      api.listLocations(),
      api.listAuthors(),
      api.listTags(),
    ]);
    setUsers(u);
    setLocations(l);
    setAuthors(a);
    setTags(t);
  };

  const loadItems = async () => {
    const list = await api.listItems({
      q: search,
      owner_id: ownerFilter,
      location_id: locationFilter,
      author: authorFilter,
      tag: tagFilter,
      status: statusFilter,
      progress_status: progressFilter,
    });
    setItems(list);
    setSelectedIds((prev) => prev.filter((id) => list.some((it) => it.id === id)));
  };

  useEffect(() => {
    if (!user) return;
    loadMetadata();
  }, [user]);

  useEffect(() => {
    if (!user) return;
    const handle = setTimeout(() => {
      loadItems();
    }, 130);
    return () => clearTimeout(handle);
  }, [user, search, ownerFilter, locationFilter, authorFilter, tagFilter, statusFilter, progressFilter]);

  const toggleGroup = (key: string) =>
    setOpenGroups((prev) => ({ ...prev, [key]: !prev[key] }));

  const resetFilters = () => {
    setSearch('');
    setOwnerFilter('');
    setLocationFilter('');
    setAuthorFilter('');
    setTagFilter('');
    setStatusFilter('');
    setProgressFilter('');
  };

  const hasFilters = Boolean(
    search || ownerFilter || locationFilter || authorFilter || tagFilter || statusFilter || progressFilter
  );

  const visibleSidebarAuthors = useMemo(() => {
    const q = authorQuickSearch.trim().toLowerCase();
    if (!q) return authors;
    return authors.filter((a) => a.name.toLowerCase().includes(q));
  }, [authors, authorQuickSearch]);

  const toggleSelectItem = (id: string) => {
    setSelectedIds((prev) => (prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id]));
  };

  const toggleSelectAll = () => {
    if (selectedIds.length === items.length) {
      setSelectedIds([]);
    } else {
      setSelectedIds(items.map((it) => it.id));
    }
  };

  if (loading) {
    return <div className="auth-wrap">Ook… Lade The Librarian…</div>;
  }

  if (needsSetup) {
    return (
      <AuthScreen
        mode="setup"
        onSuccess={(u) => {
          setNeedsSetup(false);
          setUser(u);
        }}
      />
    );
  }

  if (!user) {
    return <AuthScreen mode="login" onSuccess={(u) => setUser(u)} />;
  }

  return (
    <div>
      <header className="topbar">
        <div className="brand">
          <button
            className="btn btn-sm sidebar-toggle-btn"
            onClick={() => setMobileSidebarOpen((v) => !v)}
          >
            ☰
          </button>
          <img className="brand-icon" src="/librarian-icon.png" alt="The Librarian" />
          <div className="brand-title-wrap">
            <span className="brand-title">The Librarian</span>
            <span className="brand-sub">{items.length} Bücher angezeigt</span>
          </div>
        </div>

        <div className="topbar-search">
          <input
            className="search-input"
            type="search"
            placeholder="Suche nach Titel, Autor, Reihe, ISBN, Tag…"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
          />
        </div>

        <div className="topbar-actions">
          <div className="view-switch" role="group" aria-label="Ansicht wechseln">
            <button
              type="button"
              className={`view-switch-btn ${viewMode === 'grid' ? 'view-switch-active' : ''}`}
              onClick={() => {
                setViewMode('grid');
                setSelectedIds([]);
              }}
            >
              Kacheln
            </button>
            <button
              type="button"
              className={`view-switch-btn ${viewMode === 'compact' ? 'view-switch-active' : ''}`}
              onClick={() => {
                setViewMode('compact');
                setSelectedIds([]);
              }}
            >
              Klein
            </button>
            <button
              type="button"
              className={`view-switch-btn ${viewMode === 'list' ? 'view-switch-active' : ''}`}
              onClick={() => {
                setViewMode('list');
                setSelectedIds([]);
              }}
            >
              Liste
            </button>
          </div>
          <button className="btn btn-primary" onClick={() => setShowAdd(true)}>
            + Buch
          </button>
          <button className="btn" onClick={() => setShowSettings(true)}>
            Verwaltung
          </button>
          <span className="user-pill">{user.display_name}</span>
          <button className="btn" onClick={() => api.logout()}>
            Abmelden
          </button>
        </div>
      </header>

      <div className="app-shell">
        <aside className={`sidebar ${mobileSidebarOpen ? '' : 'sidebar-hidden-mobile'}`}>
          <div className="sidebar-group">
            <button
              className={`sidebar-item ${!hasFilters ? 'sidebar-item-active' : ''}`}
              onClick={resetFilters}
            >
              <span>Alle Bücher</span>
              <span className="sidebar-count">{items.length}</span>
            </button>
          </div>

          <div className="sidebar-group">
            <button className="sidebar-group-header" onClick={() => toggleGroup('locations')}>
              <span>Standorte</span>
              <span>{openGroups.locations ? '▾' : '▸'}</span>
            </button>
            {openGroups.locations && (
              <div className="sidebar-list">
                {locations.map((loc) => (
                  <button
                    key={loc.id}
                    className={`sidebar-item ${locationFilter === loc.id ? 'sidebar-item-active' : ''}`}
                    onClick={() => setLocationFilter(locationFilter === loc.id ? '' : loc.id)}
                  >
                    <span>{loc.name}</span>
                    <span className="sidebar-count">{loc.item_count ?? 0}</span>
                  </button>
                ))}
                {locations.length === 0 && <span className="muted">Noch keine Regale</span>}
              </div>
            )}
          </div>

          <div className="sidebar-group">
            <button className="sidebar-group-header" onClick={() => toggleGroup('authors')}>
              <span>Autoren ({authors.length})</span>
              <span>{openGroups.authors ? '▾' : '▸'}</span>
            </button>
            {openGroups.authors && (
              <div className="sidebar-list">
                {authors.length > 6 && (
                  <input
                    className="sidebar-filter-input"
                    placeholder="Autor filtern…"
                    value={authorQuickSearch}
                    onChange={(e) => setAuthorQuickSearch(e.target.value)}
                  />
                )}
                {visibleSidebarAuthors.map((a) => (
                  <button
                    key={a.id}
                    className={`sidebar-item ${authorFilter === a.name ? 'sidebar-item-active' : ''}`}
                    onClick={() => setAuthorFilter(authorFilter === a.name ? '' : a.name)}
                  >
                    <span>{a.name}</span>
                    <span className="sidebar-count">{a.item_count ?? 0}</span>
                  </button>
                ))}
                {authors.length === 0 && <span className="muted">Noch keine Autoren</span>}
              </div>
            )}
          </div>

          <div className="sidebar-group">
            <button className="sidebar-group-header" onClick={() => toggleGroup('owners')}>
              <span>Eigentümer</span>
              <span>{openGroups.owners ? '▾' : '▸'}</span>
            </button>
            {openGroups.owners && (
              <div className="sidebar-list">
                <button
                  className={`sidebar-item ${ownerFilter === 'shared' ? 'sidebar-item-active' : ''}`}
                  onClick={() => setOwnerFilter(ownerFilter === 'shared' ? '' : 'shared')}
                >
                  <span>Gemeinsam</span>
                </button>
                {users.map((u) => (
                  <button
                    key={u.id}
                    className={`sidebar-item ${ownerFilter === u.id ? 'sidebar-item-active' : ''}`}
                    onClick={() => setOwnerFilter(ownerFilter === u.id ? '' : u.id)}
                  >
                    <span>{u.display_name}</span>
                  </button>
                ))}
              </div>
            )}
          </div>

          <div className="sidebar-group">
            <button className="sidebar-group-header" onClick={() => toggleGroup('status')}>
              <span>Status</span>
              <span>{openGroups.status ? '▾' : '▸'}</span>
            </button>
            {openGroups.status && (
              <div className="sidebar-list">
                {Object.entries(STATUS_LABELS).map(([k, v]) => (
                  <button
                    key={k}
                    className={`sidebar-item ${statusFilter === k ? 'sidebar-item-active' : ''}`}
                    onClick={() => setStatusFilter(statusFilter === k ? '' : k)}
                  >
                    <span>{v}</span>
                  </button>
                ))}
              </div>
            )}
          </div>

          <div className="sidebar-group">
            <button className="sidebar-group-header" onClick={() => toggleGroup('progress')}>
              <span>Mein Lesestatus</span>
              <span>{openGroups.progress ? '▾' : '▸'}</span>
            </button>
            {openGroups.progress && (
              <div className="sidebar-list">
                {Object.entries(PROGRESS_LABELS).map(([k, v]) => (
                  <button
                    key={k}
                    className={`sidebar-item ${progressFilter === k ? 'sidebar-item-active' : ''}`}
                    onClick={() => setProgressFilter(progressFilter === k ? '' : k)}
                  >
                    <span>{v}</span>
                  </button>
                ))}
              </div>
            )}
          </div>

          <div className="sidebar-group">
            <button className="sidebar-group-header" onClick={() => toggleGroup('tags')}>
              <span>Tags ({tags.length})</span>
              <span>{openGroups.tags ? '▾' : '▸'}</span>
            </button>
            {openGroups.tags && (
              <div className="sidebar-tags">
                {tags.map((t) => (
                  <button
                    key={t.id}
                    className={`tag-pill-btn ${tagFilter === t.name ? 'tag-pill-active' : ''}`}
                    onClick={() => setTagFilter(tagFilter === t.name ? '' : t.name)}
                  >
                    {t.name} ({t.item_count ?? 0})
                  </button>
                ))}
                {tags.length === 0 && <span className="muted">Noch keine Tags</span>}
              </div>
            )}
          </div>

          <div className="sidebar-group">
            <div className="sidebar-group-header">
              <span>Akzentfarbe</span>
            </div>
            <div className="accent-swatches">
              {ACCENT_OPTIONS.map((opt) => (
                <button
                  key={opt.key}
                  type="button"
                  title={opt.label}
                  className={`swatch swatch-${opt.key} ${accent === opt.key ? 'swatch-active' : ''}`}
                  onClick={() => setAccent(opt.key)}
                />
              ))}
            </div>
          </div>
        </aside>

        <main className="main-content">
          {hasFilters && (
            <div className="active-filters-bar">
              <div className="filter-pills">
                {locationFilter && (
                  <span className="author-chip">
                    Regal: {locations.find((l) => l.id === locationFilter)?.name}
                    <button className="btn-icon-remove" onClick={() => setLocationFilter('')}>×</button>
                  </span>
                )}
                {authorFilter && (
                  <span className="author-chip">
                    Autor: {authorFilter}
                    <button className="btn-icon-remove" onClick={() => setAuthorFilter('')}>×</button>
                  </span>
                )}
                {ownerFilter && (
                  <span className="author-chip">
                    Eigentümer: {ownerFilter === 'shared' ? 'Gemeinsam' : users.find((u) => u.id === ownerFilter)?.display_name}
                    <button className="btn-icon-remove" onClick={() => setOwnerFilter('')}>×</button>
                  </span>
                )}
                {statusFilter && (
                  <span className="author-chip">
                    Status: {STATUS_LABELS[statusFilter]}
                    <button className="btn-icon-remove" onClick={() => setStatusFilter('')}>×</button>
                  </span>
                )}
                {progressFilter && (
                  <span className="author-chip">
                    Lesestatus: {PROGRESS_LABELS[progressFilter]}
                    <button className="btn-icon-remove" onClick={() => setProgressFilter('')}>×</button>
                  </span>
                )}
                {tagFilter && (
                  <span className="author-chip">
                    Tag: {tagFilter}
                    <button className="btn-icon-remove" onClick={() => setTagFilter('')}>×</button>
                  </span>
                )}
              </div>
              <button className="btn btn-sm" onClick={resetFilters}>
                Filter zurücksetzen
              </button>
            </div>
          )}

          {viewMode === 'list' && selectedIds.length > 0 && (
            <div className="bulk-bar">
              <span className="bulk-count">{selectedIds.length} Bücher markiert</span>
              <div className="row">
                <button className="btn btn-primary btn-sm" onClick={() => setShowBulkModal(true)}>
                  Gemeinsam bearbeiten
                </button>
                <button className="btn btn-sm" onClick={() => setSelectedIds([])}>
                  Auswahl aufheben
                </button>
              </div>
            </div>
          )}

          {items.length === 0 ? (
            <div className="empty-state">
              <p className="muted">Keine Bücher für diese Auswahl gefunden.</p>
              <button className="btn btn-primary" onClick={() => setShowAdd(true)}>
                + Buch hinzufügen
              </button>
            </div>
          ) : viewMode === 'grid' || viewMode === 'compact' ? (
            <div className={viewMode === 'compact' ? 'grid-compact' : 'grid'}>
              {items.map((item) => (
                <article key={item.id} className="card" onClick={() => setSelectedItem(item)}>
                  <div className="cover-box">
                    {item.cover_url ? (
                      <img src={item.cover_url} alt={item.title} loading="lazy" />
                    ) : (
                      <div className="cover-placeholder">
                        <span className="cover-placeholder-title">{item.title}</span>
                        <span className="cover-placeholder-author">
                          {item.book?.authors?.join(', ') || 'Unbekannter Autor'}
                        </span>
                      </div>
                    )}
                    {item.my_state && item.my_state.rating > 0 && (
                      <span className="rating-float">★ {item.my_state.rating}</span>
                    )}
                  </div>
                  <div className="card-body">
                    <div className="card-title">{item.title}</div>
                    <div className="card-meta">{item.book?.authors?.join(', ') || 'Unbekannter Autor'}</div>
                    {viewMode === 'grid' && (
                      <div className="badges">
                        {item.location_name && <span className="badge">{item.location_name}</span>}
                        <span className="badge badge-accent">{item.owner_name || 'Gemeinsam'}</span>
                        {item.status !== 'owned' && <span className="badge">{STATUS_LABELS[item.status]}</span>}
                        {item.my_state?.progress_status && item.my_state.progress_status !== 'unread' && (
                          <span className="badge">{PROGRESS_LABELS[item.my_state.progress_status]}</span>
                        )}
                      </div>
                    )}
                  </div>
                </article>
              ))}
            </div>
          ) : (
            <div className="list-wrap">
              <table className="list-table">
                <thead>
                  <tr>
                    <th className="col-check">
                      <input
                        type="checkbox"
                        checked={items.length > 0 && selectedIds.length === items.length}
                        onChange={toggleSelectAll}
                        aria-label="Alle auswählen"
                      />
                    </th>
                    <th>Titel</th>
                    <th>Autor</th>
                    <th>Regal</th>
                    <th>Eigentümer</th>
                    <th>Status</th>
                    <th>Bewertung</th>
                  </tr>
                </thead>
                <tbody>
                  {items.map((item) => {
                    const checked = selectedIds.includes(item.id);
                    return (
                      <tr
                        key={item.id}
                        className={checked ? 'list-row-selected' : ''}
                        onClick={() => setSelectedItem(item)}
                      >
                        <td className="col-check" onClick={(e) => e.stopPropagation()}>
                          <input
                            type="checkbox"
                            checked={checked}
                            onChange={() => toggleSelectItem(item.id)}
                            aria-label={`${item.title} auswählen`}
                          />
                        </td>
                        <td>{item.title}</td>
                        <td>{item.book?.authors?.join(', ')}</td>
                        <td>{item.location_name || '—'}</td>
                        <td>{item.owner_name || 'Gemeinsam'}</td>
                        <td>{STATUS_LABELS[item.status]}</td>
                        <td>{item.my_state?.rating ? `★ ${item.my_state.rating}` : '—'}</td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}
        </main>
      </div>

      {showAdd && (
        <BookFormModal
          users={users}
          locations={locations}
          knownAuthors={authors}
          onClose={() => setShowAdd(false)}
          onSaved={async () => {
            setShowAdd(false);
            await Promise.all([loadItems(), loadMetadata()]);
          }}
        />
      )}

      {selectedItem && (
        <BookDetailModal
          item={selectedItem}
          users={users}
          locations={locations}
          knownAuthors={authors}
          onClose={() => setSelectedItem(null)}
          onChanged={async () => {
            setSelectedItem(null);
            await Promise.all([loadItems(), loadMetadata()]);
          }}
        />
      )}

      {showBulkModal && (
        <BulkEditModal
          itemIds={selectedIds}
          users={users}
          locations={locations}
          knownAuthors={authors}
          onClose={() => setShowBulkModal(false)}
          onSaved={async () => {
            setShowBulkModal(false);
            setSelectedIds([]);
            await Promise.all([loadItems(), loadMetadata()]);
          }}
        />
      )}

      {showSettings && (
        <SettingsModal
          currentUser={user}
          users={users}
          locations={locations}
          authors={authors}
          tags={tags}
          accent={accent}
          onAccentChange={setAccent}
          onClose={() => setShowSettings(false)}
          onRefresh={async () => {
            await Promise.all([loadMetadata(), loadItems()]);
          }}
        />
      )}
    </div>
  );
}

function BulkEditModal({
  itemIds,
  users,
  locations,
  knownAuthors,
  onClose,
  onSaved,
}: {
  itemIds: string[];
  users: User[];
  locations: Location[];
  knownAuthors: Author[];
  onClose: () => void;
  onSaved: () => void;
}) {
  const [setAuthors, setSetAuthors] = useState(false);
  const [selectedAuthors, setSelectedAuthors] = useState<string[]>([]);
  const [setLocation, setSetLocation] = useState(false);
  const [locationId, setLocationId] = useState('');
  const [setOwner, setSetOwner] = useState(false);
  const [ownerId, setOwnerId] = useState('');
  const [setStatus, setSetStatus] = useState(false);
  const [status, setStatusVal] = useState<'owned' | 'wishlist' | 'lent' | 'sold'>('owned');
  const [setProgress, setSetProgress] = useState(false);
  const [progress, setProgressVal] = useState<'unread' | 'reading' | 'finished' | 'abandoned'>('finished');
  const [setRating, setSetRating] = useState(false);
  const [rating, setRatingVal] = useState(5);
  const [addTagsText, setAddTagsText] = useState('');
  const [saving, setSaving] = useState(false);
  const [err, setErr] = useState('');

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    setSaving(true);
    setErr('');
    try {
      const payload: BulkUpdatePayload = {
        item_ids: itemIds,
        set_authors: setAuthors,
        authors: setAuthors ? selectedAuthors : undefined,
        set_location: setLocation,
        location_id: setLocation ? locationId || null : undefined,
        set_owner: setOwner,
        owner_id: setOwner ? ownerId || null : undefined,
        set_status: setStatus,
        status: setStatus ? status : undefined,
        set_progress_status: setProgress,
        progress_status: setProgress ? progress : undefined,
        set_rating: setRating,
        rating: setRating ? rating : undefined,
        add_tags: addTagsText
          .split(',')
          .map((t) => t.trim())
          .filter(Boolean),
      };
      await api.bulkUpdateItems(payload);
      onSaved();
    } catch (e2) {
      setErr(e2 instanceof Error ? e2.message : 'Mehrfachbearbeitung fehlgeschlagen');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <div className="modal" onClick={(e) => e.stopPropagation()}>
        <div className="modal-header">
          <h3>{itemIds.length} Bücher gemeinsam bearbeiten</h3>
          <button className="btn" onClick={onClose}>Schließen</button>
        </div>

        <p className="muted mb-sm">Hake nur die Felder an, die du für alle markierten Bücher überschreiben möchtest:</p>

        <form className="form-grid" onSubmit={submit}>
          <div className="bulk-field-box field-full">
            <label className="bulk-check-label">
              <input type="checkbox" checked={setAuthors} onChange={(e) => setSetAuthors(e.target.checked)} />
              Autor(en) setzen
            </label>
            {setAuthors && (
              <AuthorPicker selected={selectedAuthors} knownAuthors={knownAuthors} onChange={setSelectedAuthors} />
            )}
          </div>

          <div className="bulk-field-box">
            <label className="bulk-check-label">
              <input type="checkbox" checked={setLocation} onChange={(e) => setSetLocation(e.target.checked)} />
              Standort / Regal setzen
            </label>
            {setLocation && (
              <select className="select" value={locationId} onChange={(e) => setLocationId(e.target.value)}>
                <option value="">Kein Regal</option>
                {locations.map((l) => (
                  <option key={l.id} value={l.id}>{l.name}</option>
                ))}
              </select>
            )}
          </div>

          <div className="bulk-field-box">
            <label className="bulk-check-label">
              <input type="checkbox" checked={setOwner} onChange={(e) => setSetOwner(e.target.checked)} />
              Eigentümer setzen
            </label>
            {setOwner && (
              <select className="select" value={ownerId} onChange={(e) => setOwnerId(e.target.value)}>
                <option value="">Gemeinsam</option>
                {users.map((u) => (
                  <option key={u.id} value={u.id}>{u.display_name}</option>
                ))}
              </select>
            )}
          </div>

          <div className="bulk-field-box">
            <label className="bulk-check-label">
              <input type="checkbox" checked={setStatus} onChange={(e) => setSetStatus(e.target.checked)} />
              Status setzen
            </label>
            {setStatus && (
              <select className="select" value={status} onChange={(e) => setStatusVal(e.target.value as MediaItem['status'])}>
                {Object.entries(STATUS_LABELS).map(([k, v]) => (
                  <option key={k} value={k}>{v}</option>
                ))}
              </select>
            )}
          </div>

          <div className="bulk-field-box">
            <label className="bulk-check-label">
              <input type="checkbox" checked={setProgress} onChange={(e) => setSetProgress(e.target.checked)} />
              Meinen Lesestatus setzen
            </label>
            {setProgress && (
              <select className="select" value={progress} onChange={(e) => setProgressVal(e.target.value as UserItemState['progress_status'])}>
                {Object.entries(PROGRESS_LABELS).map(([k, v]) => (
                  <option key={k} value={k}>{v}</option>
                ))}
              </select>
            )}
          </div>

          <div className="bulk-field-box">
            <label className="bulk-check-label">
              <input type="checkbox" checked={setRating} onChange={(e) => setSetRating(e.target.checked)} />
              Meine Bewertung setzen
            </label>
            {setRating && (
              <select className="select" value={rating} onChange={(e) => setRatingVal(Number(e.target.value))}>
                <option value={0}>Keine Bewertung</option>
                <option value={1}>★☆☆☆☆ (1)</option>
                <option value={2}>★★☆☆☆ (2)</option>
                <option value={3}>★★★☆☆ (3)</option>
                <option value={4}>★★★★☆ (4)</option>
                <option value={5}>★★★★★ (5)</option>
              </select>
            )}
          </div>

          <div className="bulk-field-box">
            <label className="bulk-check-label">Tags hinzufügen (optional)</label>
            <input
              className="input"
              placeholder="z. B. Scheibenwelt, Favorit"
              value={addTagsText}
              onChange={(e) => setAddTagsText(e.target.value)}
            />
          </div>

          {err && <div className="alert-err field-full">{err}</div>}
          <div className="row field-full">
            <button className="btn btn-primary" type="submit" disabled={saving}>
              {saving ? 'Übernehme…' : `Auf ${itemIds.length} Bücher anwenden`}
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}

function AuthScreen({ mode, onSuccess }: { mode: 'setup' | 'login'; onSuccess: (u: User) => void }) {
  const [username, setUsername] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    setError('');
    setBusy(true);
    try {
      const u =
        mode === 'setup'
          ? await api.setupAdmin(username, displayName || username, password)
          : await api.login(username, password);
      onSuccess(u);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Anmeldung fehlgeschlagen');
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="auth-wrap">
      <form className="auth-card" onSubmit={submit}>
        <div className="auth-hero">
          <img className="auth-hero-icon" src="/librarian-icon.png" alt="The Librarian" />
          <h2>{mode === 'setup' ? 'The Librarian einrichten' : 'The Librarian'}</h2>
          <p className="muted">
            {mode === 'setup'
              ? 'Erstelle den ersten Admin-Benutzer für eure gemeinsame Bibliothek.'
              : 'Ook! Melde dich an, um eure Bibliothek zu durchsuchen.'}
          </p>
        </div>
        <div className="field">
          <label>Benutzername</label>
          <input className="input" value={username} onChange={(e) => setUsername(e.target.value)} required />
        </div>
        {mode === 'setup' && (
          <div className="field">
            <label>Anzeigename</label>
            <input className="input" value={displayName} onChange={(e) => setDisplayName(e.target.value)} placeholder="z. B. Alex" />
          </div>
        )}
        <div className="field">
          <label>Passwort (mind. 8 Zeichen)</label>
          <input className="input" type="password" value={password} onChange={(e) => setPassword(e.target.value)} required minLength={8} />
        </div>
        {error && <div className="alert-err">{error}</div>}
        <button className="btn btn-primary" type="submit" disabled={busy}>
          {busy ? 'Bitte warten…' : mode === 'setup' ? 'Admin erstellen' : 'Anmelden'}
        </button>
      </form>
    </div>
  );
}

function AuthorPicker({
  selected,
  knownAuthors,
  onChange,
}: {
  selected: string[];
  knownAuthors: Author[];
  onChange: (next: string[]) => void;
}) {
  const [input, setInput] = useState('');
  const [open, setOpen] = useState(false);

  const suggestions = useMemo(() => {
    const q = input.trim().toLowerCase();
    const chosen = new Set(selected.map((s) => s.toLowerCase()));
    return knownAuthors
      .filter((a) => !chosen.has(a.name.toLowerCase()) && (q === '' || a.name.toLowerCase().includes(q)))
      .slice(0, 8);
  }, [input, knownAuthors, selected]);

  const exactMatch = useMemo(() => {
    const q = input.trim().toLowerCase();
    if (!q) return true;
    return (
      selected.some((s) => s.toLowerCase() === q) ||
      knownAuthors.some((a) => a.name.toLowerCase() === q)
    );
  }, [input, knownAuthors, selected]);

  const addAuthor = (name: string) => {
    const clean = name.trim();
    if (!clean) return;
    if (!selected.some((s) => s.toLowerCase() === clean.toLowerCase())) {
      onChange([...selected, clean]);
    }
    setInput('');
    setOpen(false);
  };

  const removeAuthor = (name: string) => {
    onChange(selected.filter((s) => s !== name));
  };

  const onKeyDown = (e: KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'Enter' || e.key === ',') {
      e.preventDefault();
      if (input.trim()) addAuthor(input);
    }
  };

  return (
    <div className="author-picker">
      {selected.length > 0 && (
        <div className="chip-list">
          {selected.map((name) => (
            <span key={name} className="author-chip">
              {name}
              <button type="button" className="btn-icon-remove" onClick={() => removeAuthor(name)}>×</button>
            </span>
          ))}
        </div>
      )}
      <input
        className="input"
        value={input}
        placeholder="Bekannten Autor wählen oder neuen Namen eingeben…"
        onFocus={() => setOpen(true)}
        onBlur={() => setTimeout(() => setOpen(false), 160)}
        onChange={(e) => {
          setInput(e.target.value);
          setOpen(true);
        }}
        onKeyDown={onKeyDown}
      />
      {open && (suggestions.length > 0 || !exactMatch) && (
        <div className="autocomplete-menu">
          {suggestions.map((a) => (
            <button
              key={a.id}
              type="button"
              className="autocomplete-item"
              onMouseDown={(e) => {
                e.preventDefault();
                addAuthor(a.name);
              }}
            >
              <span>{a.name}</span>
              <span className="muted">{a.item_count ?? 0} Bücher</span>
            </button>
          ))}
          {!exactMatch && input.trim() && (
            <button
              type="button"
              className="autocomplete-item autocomplete-create"
              onMouseDown={(e) => {
                e.preventDefault();
                addAuthor(input);
              }}
            >
              <span>+ „{input.trim()}“ als neuen Autor anlegen</span>
            </button>
          )}
        </div>
      )}
    </div>
  );
}

function BookFormModal({
  initial,
  users,
  locations,
  knownAuthors,
  onClose,
  onSaved,
}: {
  initial?: MediaItem;
  users: User[];
  locations: Location[];
  knownAuthors: Author[];
  onClose: () => void;
  onSaved: () => void;
}) {
  const [isbnQuery, setIsbnQuery] = useState(initial?.barcode ?? '');
  const [lookupBusy, setLookupBusy] = useState(false);
  const [duplicates, setDuplicates] = useState<MediaItem[]>([]);
  const [title, setTitle] = useState(initial?.title ?? '');
  const [subtitle, setSubtitle] = useState(initial?.subtitle ?? '');
  const [selectedAuthors, setSelectedAuthors] = useState<string[]>(initial?.book?.authors ?? []);
  const [publisher, setPublisher] = useState(initial?.book?.publisher ?? '');
  const [year, setYear] = useState(initial?.book?.published_year ? String(initial.book.published_year) : '');
  const [pages, setPages] = useState(initial?.book?.page_count ? String(initial.book.page_count) : '');
  const [language, setLanguage] = useState(initial?.book?.language ?? 'de');
  const [seriesName, setSeriesName] = useState(initial?.book?.series_name ?? '');
  const [seriesIndex, setSeriesIndex] = useState(initial?.book?.series_index ?? '');
  const [description, setDescription] = useState(initial?.book?.description ?? '');
  const [coverUrl, setCoverUrl] = useState(initial?.cover_url ?? '');
  const [locationId, setLocationId] = useState(initial?.location_id ?? '');
  const [ownerId, setOwnerId] = useState(initial?.owner_id ?? '');
  const [status, setStatus] = useState<MediaItem['status']>(initial?.status ?? 'owned');
  const [lentTo, setLentTo] = useState(initial?.lent_to ?? '');
  const [tagsText, setTagsText] = useState(initial?.tags?.join(', ') ?? '');
  const [notes, setNotes] = useState(initial?.notes ?? '');
  const [error, setError] = useState('');
  const [saving, setSaving] = useState(false);

  const runLookup = async () => {
    if (!isbnQuery.trim()) return;
    setLookupBusy(true);
    setError('');
    try {
      const { result, existing_items } = await api.lookupISBN(isbnQuery);
      setDuplicates(existing_items);
      if (result.title) setTitle(result.title);
      if (result.subtitle) setSubtitle(result.subtitle);
      if (result.authors?.length) setSelectedAuthors(result.authors);
      if (result.publisher) setPublisher(result.publisher);
      if (result.published_year) setYear(String(result.published_year));
      if (result.page_count) setPages(String(result.page_count));
      if (result.language) setLanguage(result.language);
      if (result.series_name) setSeriesName(result.series_name);
      if (result.series_index) setSeriesIndex(result.series_index);
      if (result.description) setDescription(result.description);
      if (result.cover_url) setCoverUrl(result.cover_url);
      if (result.isbn13) setIsbnQuery(result.isbn13);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'ISBN-Abfrage fehlgeschlagen');
    } finally {
      setLookupBusy(false);
    }
  };

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    setSaving(true);
    setError('');
    try {
      const cleanIsbn = isbnQuery.replace(/[^0-9X]/gi, '');
      const payload: CreateItemPayload = {
        media_type: 'book',
        title,
        subtitle,
        barcode: isbnQuery,
        cover_url: coverUrl,
        location_id: locationId || null,
        owner_id: ownerId || null,
        status,
        lent_to: status === 'lent' ? lentTo : '',
        lent_at: '',
        notes,
        tags: tagsText
          .split(',')
          .map((t) => t.trim())
          .filter(Boolean),
        book: {
          ...emptyBook(),
          authors: selectedAuthors,
          isbn13: cleanIsbn.length === 13 ? cleanIsbn : initial?.book?.isbn13 ?? '',
          isbn10: cleanIsbn.length === 10 ? cleanIsbn : initial?.book?.isbn10 ?? '',
          publisher,
          published_year: parseInt(year, 10) || 0,
          page_count: parseInt(pages, 10) || 0,
          language,
          series_name: seriesName,
          series_index: seriesIndex,
          description,
        },
      };
      if (initial) {
        await api.updateItem(initial.id, payload);
      } else {
        await api.createItem(payload);
      }
      onSaved();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Speichern fehlgeschlagen');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <div className="modal" onClick={(e) => e.stopPropagation()}>
        <div className="modal-header">
          <h3>{initial ? 'Buch bearbeiten' : 'Buch hinzufügen'}</h3>
          <button className="btn" onClick={onClose}>Schließen</button>
        </div>

        {!initial && (
          <div className="lookup-preview-row">
            {coverUrl && <img className="lookup-thumb" src={coverUrl} alt="Cover Vorschau" />}
            <input
              className="input"
              placeholder="ISBN-13 oder ISBN-10 eingeben…"
              value={isbnQuery}
              onChange={(e) => setIsbnQuery(e.target.value)}
            />
            <button type="button" className="btn btn-primary" onClick={runLookup} disabled={lookupBusy}>
              {lookupBusy ? 'Suche…' : 'ISBN abrufen'}
            </button>
          </div>
        )}

        {duplicates.length > 0 && (
          <div className="alert-warn">
            Achtung: Diese ISBN ist bereits {duplicates.length}× vorhanden (
            {duplicates.map((d) => `${d.title} – ${d.location_name || 'Ohne Regal'}`).join(', ')}).
          </div>
        )}

        <form className="form-grid" onSubmit={handleSubmit}>
          <div className="field field-full">
            <label>Titel *</label>
            <input className="input" value={title} onChange={(e) => setTitle(e.target.value)} required />
          </div>
          <div className="field field-full">
            <label>Untertitel</label>
            <input className="input" value={subtitle} onChange={(e) => setSubtitle(e.target.value)} />
          </div>
          <div className="field field-full">
            <label>Autoren</label>
            <AuthorPicker selected={selectedAuthors} knownAuthors={knownAuthors} onChange={setSelectedAuthors} />
          </div>
          <div className="field">
            <label>Regal / Standort</label>
            <select className="select" value={locationId} onChange={(e) => setLocationId(e.target.value)}>
              <option value="">Kein Regal</option>
              {locations.map((l) => (
                <option key={l.id} value={l.id}>{l.name}</option>
              ))}
            </select>
          </div>
          <div className="field">
            <label>Eigentümer</label>
            <select className="select" value={ownerId} onChange={(e) => setOwnerId(e.target.value)}>
              <option value="">Gemeinsam</option>
              {users.map((u) => (
                <option key={u.id} value={u.id}>{u.display_name}</option>
              ))}
            </select>
          </div>
          <div className="field">
            <label>Status</label>
            <select className="select" value={status} onChange={(e) => setStatus(e.target.value as MediaItem['status'])}>
              {Object.entries(STATUS_LABELS).map(([k, v]) => (
                <option key={k} value={k}>{v}</option>
              ))}
            </select>
          </div>
          {status === 'lent' && (
            <div className="field">
              <label>Verliehen an</label>
              <input className="input" value={lentTo} onChange={(e) => setLentTo(e.target.value)} />
            </div>
          )}
          <div className="field">
            <label>Verlag</label>
            <input className="input" value={publisher} onChange={(e) => setPublisher(e.target.value)} />
          </div>
          <div className="field">
            <label>Jahr</label>
            <input className="input" type="number" value={year} onChange={(e) => setYear(e.target.value)} />
          </div>
          <div className="field">
            <label>Seiten</label>
            <input className="input" type="number" value={pages} onChange={(e) => setPages(e.target.value)} />
          </div>
          <div className="field">
            <label>Sprache</label>
            <input className="input" value={language} onChange={(e) => setLanguage(e.target.value)} />
          </div>
          <div className="field">
            <label>Reihe</label>
            <input className="input" value={seriesName} onChange={(e) => setSeriesName(e.target.value)} />
          </div>
          <div className="field">
            <label>Band</label>
            <input className="input" value={seriesIndex} onChange={(e) => setSeriesIndex(e.target.value)} />
          </div>
          <div className="field field-full">
            <label>Tags (kommagetrennt)</label>
            <input className="input" value={tagsText} onChange={(e) => setTagsText(e.target.value)} placeholder="z. B. Fantasy, Scheibenwelt" />
          </div>
          <div className="field field-full">
            <label>Klappentext</label>
            <textarea className="textarea" rows={3} value={description} onChange={(e) => setDescription(e.target.value)} />
          </div>
          <div className="field field-full">
            <label>Notizen</label>
            <textarea className="textarea" rows={2} value={notes} onChange={(e) => setNotes(e.target.value)} />
          </div>
          {error && <div className="alert-err field-full">{error}</div>}
          <div className="row field-full">
            <button className="btn btn-primary" type="submit" disabled={saving}>
              {saving ? 'Speichere…' : 'Speichern'}
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}

function BookDetailModal({
  item,
  users,
  locations,
  knownAuthors,
  onClose,
  onChanged,
}: {
  item: MediaItem;
  users: User[];
  locations: Location[];
  knownAuthors: Author[];
  onClose: () => void;
  onChanged: () => void;
}) {
  const [editing, setEditing] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [fetchingCover, setFetchingCover] = useState(false);
  const [coverMsg, setCoverMsg] = useState('');
  const [progress, setProgress] = useState<UserItemState['progress_status']>(item.my_state?.progress_status ?? 'unread');
  const [rating, setRating] = useState<number>(item.my_state?.rating ?? 0);
  const [personalNotes, setPersonalNotes] = useState<string>(item.my_state?.personal_notes ?? '');

  if (editing) {
    return (
      <BookFormModal
        initial={item}
        users={users}
        locations={locations}
        knownAuthors={knownAuthors}
        onClose={() => setEditing(false)}
        onSaved={onChanged}
      />
    );
  }

  const saveState = async () => {
    await api.updateState(item.id, { progress_status: progress, rating, personal_notes: personalNotes });
    onChanged();
  };

  const handleCoverFile = async (file?: File) => {
    if (!file) return;
    await api.uploadCover(item.id, file);
    onChanged();
  };

  const handleAutoFetchCover = async () => {
    setFetchingCover(true);
    setCoverMsg('');
    try {
      await api.fetchCover(item.id);
      onChanged();
    } catch (err) {
      setCoverMsg(err instanceof Error ? err.message : 'Kein Cover gefunden');
    } finally {
      setFetchingCover(false);
    }
  };

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <div className="modal" onClick={(e) => e.stopPropagation()}>
        <div className="modal-header">
          <h3>{item.title}</h3>
          <div className="row">
            <button className="btn" onClick={() => setEditing(true)}>Bearbeiten</button>
            <button className="btn" onClick={onClose}>Schließen</button>
          </div>
        </div>

        <div className="form-grid">
          <div className="detail-cover-col">
            <div className="detail-cover-frame">
              <div className="cover-box">
                {item.cover_url ? (
                  <img src={item.cover_url} alt={item.title} />
                ) : (
                  <div className="cover-placeholder">
                    <span className="cover-placeholder-title">{item.title}</span>
                  </div>
                )}
              </div>
            </div>
            <div className="row">
              {item.barcode && (
                <button className="btn btn-primary btn-sm" onClick={handleAutoFetchCover} disabled={fetchingCover}>
                  {fetchingCover ? 'Suche…' : 'Cover automatisch laden'}
                </button>
              )}
              <label className="btn btn-sm">
                Cover hochladen
                <input
                  type="file"
                  accept="image/jpeg,image/png,image/webp"
                  hidden
                  onChange={(e) => handleCoverFile(e.target.files?.[0])}
                />
              </label>
            </div>
            {coverMsg && <span className="alert-err">{coverMsg}</span>}
          </div>

          <div className="field">
            {item.subtitle && <p className="muted">{item.subtitle}</p>}
            <p><strong>Autor:</strong> {item.book?.authors?.join(', ') || '—'}</p>
            <p><strong>Regal:</strong> {item.location_name || '—'}</p>
            <p><strong>Eigentümer:</strong> {item.owner_name || 'Gemeinsam'}</p>
            <p><strong>Status:</strong> {STATUS_LABELS[item.status]}{item.lent_to ? ` (${item.lent_to})` : ''}</p>
            {item.barcode && <p><strong>ISBN:</strong> {item.barcode}</p>}
            {item.book?.publisher && <p><strong>Verlag:</strong> {item.book.publisher} ({item.book.published_year || '—'})</p>}
            {item.book?.series_name && <p><strong>Reihe:</strong> {item.book.series_name} {item.book.series_index}</p>}
            {item.tags.length > 0 && (
              <div className="badges">
                {item.tags.map((t) => (
                  <span key={t} className="badge badge-accent">{t}</span>
                ))}
              </div>
            )}
          </div>

          {item.book?.description && (
            <div className="field field-full">
              <label>Klappentext</label>
              <p>{item.book.description}</p>
            </div>
          )}

          <div className="field field-full section-divider">
            <label>Mein persönlicher Lesestatus & Bewertung</label>
            <div className="row">
              <select className="select" value={progress} onChange={(e) => setProgress(e.target.value as UserItemState['progress_status'])}>
                {Object.entries(PROGRESS_LABELS).map(([k, v]) => (
                  <option key={k} value={k}>{v}</option>
                ))}
              </select>
              <select className="select" value={rating} onChange={(e) => setRating(Number(e.target.value))}>
                <option value={0}>Keine Bewertung</option>
                <option value={1}>★☆☆☆☆ (1)</option>
                <option value={2}>★★☆☆☆ (2)</option>
                <option value={3}>★★★☆☆ (3)</option>
                <option value={4}>★★★★☆ (4)</option>
                <option value={5}>★★★★★ (5)</option>
              </select>
              <button className="btn btn-primary" onClick={saveState}>Speichern</button>
            </div>
            <textarea
              className="textarea"
              rows={2}
              placeholder="Persönliche Notiz…"
              value={personalNotes}
              onChange={(e) => setPersonalNotes(e.target.value)}
            />
          </div>

          <div className="field field-full section-divider">
            {!confirmDelete ? (
              <button className="btn btn-danger" onClick={() => setConfirmDelete(true)}>
                Buch löschen
              </button>
            ) : (
              <div className="row">
                <span className="alert-err">Wirklich löschen?</span>
                <button className="btn btn-danger" onClick={async () => { await api.deleteItem(item.id); onChanged(); }}>
                  Ja, endgültig löschen
                </button>
                <button className="btn" onClick={() => setConfirmDelete(false)}>Abbrechen</button>
              </div>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}

function SettingsModal({
  currentUser,
  users,
  locations,
  authors,
  tags,
  accent,
  onAccentChange,
  onClose,
  onRefresh,
}: {
  currentUser: User;
  users: User[];
  locations: Location[];
  authors: Author[];
  tags: Tag[];
  accent: AccentKey;
  onAccentChange: (a: AccentKey) => void;
  onClose: () => void;
  onRefresh: () => Promise<void>;
}) {
  const [locName, setLocName] = useState('');
  const [locDesc, setLocDesc] = useState('');
  const [editingLocId, setEditingLocId] = useState<string | null>(null);
  const [editLocName, setEditLocName] = useState('');
  const [editLocDesc, setEditLocDesc] = useState('');

  const [authorName, setAuthorName] = useState('');
  const [editingAuthorId, setEditingAuthorId] = useState<string | null>(null);
  const [editAuthorName, setEditAuthorName] = useState('');

  const [tagName, setTagName] = useState('');
  const [editingTagId, setEditingTagId] = useState<string | null>(null);
  const [editTagName, setEditTagName] = useState('');

  const [newUsername, setNewUsername] = useState('');
  const [newDisplay, setNewDisplay] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [err, setErr] = useState('');

  const runSafe = async (fn: () => Promise<void>) => {
    setErr('');
    try {
      await fn();
      await onRefresh();
    } catch (e2) {
      setErr(e2 instanceof Error ? e2.message : 'Fehler');
    }
  };

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <div className="modal" onClick={(e) => e.stopPropagation()}>
        <div className="modal-header">
          <h3>Verwaltung</h3>
          <button className="btn" onClick={onClose}>Schließen</button>
        </div>

        {err && <div className="alert-err mb-sm">{err}</div>}

        <div className="settings-section">
          <h4>Akzentfarbe</h4>
          <div className="accent-swatches">
            {ACCENT_OPTIONS.map((opt) => (
              <button
                key={opt.key}
                type="button"
                title={opt.label}
                className={`swatch swatch-${opt.key} ${accent === opt.key ? 'swatch-active' : ''}`}
                onClick={() => onAccentChange(opt.key)}
              />
            ))}
          </div>
        </div>

        <div className="settings-section">
          <h4>Regale / Standorte ({locations.length})</h4>
          <form
            className="row-nowrap mb-sm"
            onSubmit={(e) => {
              e.preventDefault();
              runSafe(async () => {
                await api.createLocation(locName, locDesc);
                setLocName('');
                setLocDesc('');
              });
            }}
          >
            <input className="input" placeholder="Neues Regal" value={locName} onChange={(e) => setLocName(e.target.value)} required />
            <input className="input" placeholder="Beschreibung" value={locDesc} onChange={(e) => setLocDesc(e.target.value)} />
            <button className="btn btn-primary" type="submit">Anlegen</button>
          </form>
          <div className="manage-list">
            {locations.map((l) => (
              <div key={l.id} className="manage-row">
                {editingLocId === l.id ? (
                  <div className="row-nowrap" style={{ flex: 1 }}>
                    <input className="input" value={editLocName} onChange={(e) => setEditLocName(e.target.value)} />
                    <input className="input" value={editLocDesc} onChange={(e) => setEditLocDesc(e.target.value)} placeholder="Beschreibung" />
                    <button
                      className="btn btn-primary btn-sm"
                      onClick={() =>
                        runSafe(async () => {
                          await api.updateLocation(l.id, editLocName, editLocDesc);
                          setEditingLocId(null);
                        })
                      }
                    >
                      Speichern
                    </button>
                    <button className="btn btn-sm" onClick={() => setEditingLocId(null)}>Abbrechen</button>
                  </div>
                ) : (
                  <>
                    <div className="manage-row-info">
                      <span className="manage-row-name">{l.name} ({l.item_count ?? 0})</span>
                      {l.description && <span className="muted">{l.description}</span>}
                    </div>
                    <div className="row">
                      <button
                        className="btn btn-sm"
                        onClick={() => {
                          setEditingLocId(l.id);
                          setEditLocName(l.name);
                          setEditLocDesc(l.description);
                        }}
                      >
                        ✎ Bearbeiten
                      </button>
                      <button
                        className="btn btn-sm"
                        onClick={() => runSafe(() => api.deleteLocation(l.id))}
                      >
                        ×
                      </button>
                    </div>
                  </>
                )}
              </div>
            ))}
          </div>
        </div>

        <div className="settings-section">
          <h4>Autoren ({authors.length})</h4>
          <form
            className="row-nowrap mb-sm"
            onSubmit={(e) => {
              e.preventDefault();
              runSafe(async () => {
                await api.createAuthor(authorName);
                setAuthorName('');
              });
            }}
          >
            <input className="input" placeholder="Neuen Autor anlegen (z. B. Terry Pratchett)" value={authorName} onChange={(e) => setAuthorName(e.target.value)} required />
            <button className="btn btn-primary" type="submit">Anlegen</button>
          </form>
          <div className="manage-list">
            {authors.map((a) => (
              <div key={a.id} className="manage-row">
                {editingAuthorId === a.id ? (
                  <div className="row-nowrap" style={{ flex: 1 }}>
                    <input className="input" value={editAuthorName} onChange={(e) => setEditAuthorName(e.target.value)} />
                    <button
                      className="btn btn-primary btn-sm"
                      onClick={() =>
                        runSafe(async () => {
                          await api.updateAuthor(a.id, editAuthorName);
                          setEditingAuthorId(null);
                        })
                      }
                    >
                      Speichern
                    </button>
                    <button className="btn btn-sm" onClick={() => setEditingAuthorId(null)}>Abbrechen</button>
                  </div>
                ) : (
                  <>
                    <span className="manage-row-name">{a.name} ({a.item_count ?? 0})</span>
                    <div className="row">
                      <button
                        className="btn btn-sm"
                        onClick={() => {
                          setEditingAuthorId(a.id);
                          setEditAuthorName(a.name);
                        }}
                      >
                        ✎ Bearbeiten
                      </button>
                      <button
                        className="btn btn-sm"
                        onClick={() => runSafe(() => api.deleteAuthor(a.id))}
                      >
                        ×
                      </button>
                    </div>
                  </>
                )}
              </div>
            ))}
          </div>
        </div>

        <div className="settings-section">
          <h4>Tags ({tags.length})</h4>
          <form
            className="row-nowrap mb-sm"
            onSubmit={(e) => {
              e.preventDefault();
              runSafe(async () => {
                await api.createTag(tagName);
                setTagName('');
              });
            }}
          >
            <input className="input" placeholder="Neues Tag anlegen (z. B. Scheibenwelt)" value={tagName} onChange={(e) => setTagName(e.target.value)} required />
            <button className="btn btn-primary" type="submit">Anlegen</button>
          </form>
          <div className="manage-list">
            {tags.map((t) => (
              <div key={t.id} className="manage-row">
                {editingTagId === t.id ? (
                  <div className="row-nowrap" style={{ flex: 1 }}>
                    <input className="input" value={editTagName} onChange={(e) => setEditTagName(e.target.value)} />
                    <button
                      className="btn btn-primary btn-sm"
                      onClick={() =>
                        runSafe(async () => {
                          await api.updateTag(t.id, editTagName);
                          setEditingTagId(null);
                        })
                      }
                    >
                      Speichern
                    </button>
                    <button className="btn btn-sm" onClick={() => setEditingTagId(null)}>Abbrechen</button>
                  </div>
                ) : (
                  <>
                    <span className="manage-row-name">{t.name} ({t.item_count ?? 0})</span>
                    <div className="row">
                      <button
                        className="btn btn-sm"
                        onClick={() => {
                          setEditingTagId(t.id);
                          setEditTagName(t.name);
                        }}
                      >
                        ✎ Bearbeiten
                      </button>
                      <button
                        className="btn btn-sm"
                        onClick={() => runSafe(() => api.deleteTag(t.id))}
                      >
                        ×
                      </button>
                    </div>
                  </>
                )}
              </div>
            ))}
          </div>
        </div>

        {currentUser.is_admin && (
          <div className="settings-section">
            <h4>Benutzer ({users.length})</h4>
            <div className="badges mb-sm">
              {users.map((u) => (
                <span key={u.id} className="badge badge-accent">{u.display_name} (@{u.username}){u.is_admin ? ' · Admin' : ''}</span>
              ))}
            </div>
            <form
              className="form-grid"
              onSubmit={(e) => {
                e.preventDefault();
                runSafe(async () => {
                  await api.createUser(newUsername, newDisplay || newUsername, newPassword, false);
                  setNewUsername('');
                  setNewDisplay('');
                  setNewPassword('');
                });
              }}
            >
              <input className="input" placeholder="Benutzername" value={newUsername} onChange={(e) => setNewUsername(e.target.value)} required />
              <input className="input" placeholder="Anzeigename" value={newDisplay} onChange={(e) => setNewDisplay(e.target.value)} />
              <input className="input" type="password" placeholder="Passwort (mind. 8 Zeichen)" value={newPassword} onChange={(e) => setNewPassword(e.target.value)} required minLength={8} />
              <button className="btn btn-primary" type="submit">Benutzer hinzufügen</button>
            </form>
          </div>
        )}

        <div className="settings-section">
          <h4>Export & Backup</h4>
          <div className="row">
            <a className="btn" href="/api/v1/export/json">JSON exportieren</a>
            <a className="btn" href="/api/v1/export/csv">CSV exportieren</a>
          </div>
        </div>
      </div>
    </div>
  );
}
