import type {
  Author,
  BookLookupResult,
  BulkUpdatePayload,
  CreateItemPayload,
  Location,
  MediaItem,
  Tag,
  User,
  UserItemState,
} from './types';

let csrfToken = '';

function setCsrf(token?: string) {
  if (token) {
    csrfToken = token;
  }
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const headers = new Headers(init?.headers ?? {});
  if (init?.body && !(init.body instanceof FormData) && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json');
  }
  const method = (init?.method ?? 'GET').toUpperCase();
  if (csrfToken && ['POST', 'PUT', 'PATCH', 'DELETE'].includes(method)) {
    headers.set('X-CSRF-Token', csrfToken);
  }

  const res = await fetch(path, {
    ...init,
    headers,
    credentials: 'include',
  });

  if (!res.ok) {
    let message = `Fehler (${res.status})`;
    try {
      const errBody = await res.json();
      if (errBody?.error) message = errBody.error;
    } catch {
      // ignore parse failure
    }
    throw new Error(message);
  }

  return res.json() as Promise<T>;
}

export const api = {
  async getSetupStatus(): Promise<{ needs_setup: boolean }> {
    const res = await request<{ needs_setup: boolean; csrf_token?: string }>('/api/v1/setup/status');
    setCsrf(res.csrf_token);
    return { needs_setup: res.needs_setup };
  },

  async setupAdmin(username: string, displayName: string, password: string): Promise<User> {
    const res = await request<{ user: User; csrf_token?: string }>('/api/v1/setup', {
      method: 'POST',
      body: JSON.stringify({ username, display_name: displayName, password }),
    });
    setCsrf(res.csrf_token);
    return res.user;
  },

  async login(username: string, password: string): Promise<User> {
    const res = await request<{ user: User; csrf_token?: string }>('/api/v1/auth/login', {
      method: 'POST',
      body: JSON.stringify({ username, password, device_name: 'Web Browser' }),
    });
    setCsrf(res.csrf_token);
    return res.user;
  },

  async logout(): Promise<void> {
    await request('/api/v1/auth/logout', { method: 'POST' });
    csrfToken = '';
    window.location.href = '/';
  },

  async getMe(): Promise<User | null> {
    try {
      const res = await request<{ user: User; csrf_token?: string }>('/api/v1/auth/me');
      setCsrf(res.csrf_token);
      return res.user;
    } catch {
      return null;
    }
  },

  async listUsers(): Promise<User[]> {
    const res = await request<{ users: User[] }>('/api/v1/users');
    return res.users;
  },

  async createUser(username: string, displayName: string, password: string, isAdmin: boolean): Promise<User> {
    const res = await request<{ user: User }>('/api/v1/users', {
      method: 'POST',
      body: JSON.stringify({ username, display_name: displayName, password, is_admin: isAdmin }),
    });
    return res.user;
  },

  async listItems(params: Record<string, string>): Promise<MediaItem[]> {
    const qs = new URLSearchParams();
    for (const [k, v] of Object.entries(params)) {
      if (v) qs.set(k, v);
    }
    const query = qs.toString();
    const res = await request<{ items: MediaItem[] }>(`/api/v1/items${query ? '?' + query : ''}`);
    return res.items;
  },

  async createItem(payload: CreateItemPayload): Promise<MediaItem> {
    const res = await request<{ item: MediaItem }>('/api/v1/items', {
      method: 'POST',
      body: JSON.stringify(payload),
    });
    return res.item;
  },

  async updateItem(id: string, payload: CreateItemPayload): Promise<MediaItem> {
    const res = await request<{ item: MediaItem }>(`/api/v1/items/${encodeURIComponent(id)}`, {
      method: 'PATCH',
      body: JSON.stringify(payload),
    });
    return res.item;
  },

  async deleteItem(id: string): Promise<void> {
    await request(`/api/v1/items/${encodeURIComponent(id)}`, { method: 'DELETE' });
  },

  async bulkUpdateItems(payload: BulkUpdatePayload): Promise<number> {
    const res = await request<{ updated: number }>('/api/v1/items/bulk', {
      method: 'POST',
      body: JSON.stringify(payload),
    });
    return res.updated;
  },

  async updateState(id: string, state: UserItemState): Promise<UserItemState> {
    const res = await request<{ state: UserItemState }>(`/api/v1/items/${encodeURIComponent(id)}/state`, {
      method: 'PUT',
      body: JSON.stringify(state),
    });
    return res.state;
  },

  async uploadCover(id: string, file: File): Promise<string> {
    const fd = new FormData();
    fd.append('cover', file);
    const res = await request<{ cover_url: string }>(`/api/v1/items/${encodeURIComponent(id)}/cover`, {
      method: 'POST',
      body: fd,
    });
    return res.cover_url;
  },

  async fetchCover(id: string): Promise<string> {
    const res = await request<{ cover_url: string }>(`/api/v1/items/${encodeURIComponent(id)}/cover/fetch`, {
      method: 'POST',
    });
    return res.cover_url;
  },

  async lookupISBN(isbn: string): Promise<{ result: BookLookupResult; existing_items: MediaItem[] }> {
    return request(`/api/v1/lookup/isbn/${encodeURIComponent(isbn.trim())}`);
  },

  async listLocations(): Promise<Location[]> {
    const res = await request<{ locations: Location[] }>('/api/v1/locations');
    return res.locations;
  },

  async createLocation(name: string, description: string): Promise<Location> {
    const res = await request<{ location: Location }>('/api/v1/locations', {
      method: 'POST',
      body: JSON.stringify({ name, description }),
    });
    return res.location;
  },

  async updateLocation(id: string, name: string, description: string): Promise<Location> {
    const res = await request<{ location: Location }>(`/api/v1/locations/${encodeURIComponent(id)}`, {
      method: 'PATCH',
      body: JSON.stringify({ name, description }),
    });
    return res.location;
  },

  async deleteLocation(id: string): Promise<void> {
    await request(`/api/v1/locations/${encodeURIComponent(id)}`, { method: 'DELETE' });
  },

  async listAuthors(): Promise<Author[]> {
    const res = await request<{ authors: Author[] }>('/api/v1/authors');
    return res.authors;
  },

  async createAuthor(name: string): Promise<Author> {
    const res = await request<{ author: Author }>('/api/v1/authors', {
      method: 'POST',
      body: JSON.stringify({ name }),
    });
    return res.author;
  },

  async updateAuthor(id: string, name: string): Promise<Author> {
    const res = await request<{ author: Author }>(`/api/v1/authors/${encodeURIComponent(id)}`, {
      method: 'PATCH',
      body: JSON.stringify({ name }),
    });
    return res.author;
  },

  async deleteAuthor(id: string): Promise<void> {
    await request(`/api/v1/authors/${encodeURIComponent(id)}`, { method: 'DELETE' });
  },

  async listTags(): Promise<Tag[]> {
    const res = await request<{ tags: Tag[] }>('/api/v1/tags');
    return res.tags;
  },

  async createTag(name: string): Promise<Tag> {
    const res = await request<{ tag: Tag }>('/api/v1/tags', {
      method: 'POST',
      body: JSON.stringify({ name }),
    });
    return res.tag;
  },

  async updateTag(id: string, name: string): Promise<Tag> {
    const res = await request<{ tag: Tag }>(`/api/v1/tags/${encodeURIComponent(id)}`, {
      method: 'PATCH',
      body: JSON.stringify({ name }),
    });
    return res.tag;
  },

  async deleteTag(id: string): Promise<void> {
    await request(`/api/v1/tags/${encodeURIComponent(id)}`, { method: 'DELETE' });
  },
};
