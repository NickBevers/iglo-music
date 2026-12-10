let token = '';
export const setToken = value => { token = value.trim(); };
export function authHeaders() { return token ? { Authorization: `Bearer ${token}` } : {}; }
export async function request(path, method = 'GET', body, options = {}) {
  const headers = authHeaders();
  if (method !== 'GET') headers['X-Iglo-Request'] = '1';
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  const response = await fetch(path, { ...options, method, headers, body: body === undefined ? undefined : JSON.stringify(body), cache: 'no-store', credentials: 'omit', redirect: 'error' });
  if (!response.ok) {
    let message = response.status === 401 ? 'Check your player token.' : `Request failed (${response.status}).`;
    if (response.status !== 401) { try { message = (await response.json()).error || message; } catch {} }
    throw Object.assign(new Error(message), { status: response.status });
  }
  return response.status === 204 ? null : response.json();
}
export const library = path => request(`/library/api/${path}`);
export const post = (path, body) => request(`/api/${path}`, 'POST', body);
