let token = '';
export function setAccessToken(value: string) { token = value; }
export class ApiFailure extends Error {
  constructor(public status: number, message: string, public fields: Record<string,string> = {}) { super(message); }
}
export async function api<T>(path: string, method = 'GET', body?: unknown, headers: Record<string,string> = {}, signal?: AbortSignal): Promise<T> {
  let response: Response;
  try {
    response = await fetch('/api/v1' + path, {
      method, signal,
      headers: { ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}), ...(token ? { Authorization: 'Bearer ' + token } : {}), ...headers },
      ...(body !== undefined ? { body: JSON.stringify(body) } : {}),
    });
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') throw error;
    throw new ApiFailure(0, 'Could not reach the server. Your checkout key is preserved; retry when connected.');
  }
  if (!response.ok) {
    let data: { message?: string; fieldErrors?: Record<string,string> } = {};
    try { data = await response.json(); } catch { /* proxy/network response may not be JSON */ }
    if (response.status === 401 && token) window.dispatchEvent(new Event('session-expired'));
    throw new ApiFailure(response.status, data.message || 'The request could not be completed.', data.fieldErrors);
  }
  if (response.status === 204) return undefined as T;
  return response.json();
}
