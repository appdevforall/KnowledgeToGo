// sockets/forgejo.status.ts -- K2GO-422
//
// Read-only status of the box Forgejo, so the app can decide the post-install repos action
// (install repos / update repos / blocked) WITHOUT mutating anything. Every check is an in-process
// HTTP call to Forgejo's API (no CLI, no fork), so it works even when dash-node was relaunched
// off-proot (the fork-heavy seed path cannot -- ADR-5343). Talks to Forgejo DIRECTLY on :3300, like
// forgejo.session.ts (nginx strips the /forgejo prefix). Localhost-only, like all of /k2go-api.
import { getCredential } from './credentials';
import { FORGEJO_BASE, PAGE_TIMEOUT_MS, SIGN_IN_TIMEOUT_MS } from './forgejo.session';

const API = `${FORGEJO_BASE}/api/v1`;
// The org the seed creates (static/forgejo/orchestration FORGEJO_ORG). Overridable to match the box.
const ORG = process.env.K2GO_FORGEJO_ORG || 'AppDevForAll';

export interface ForgejoStatus {
    /** Forgejo gave a usable answer. False = the other fields are not known. */
    reachable: boolean;
    /** The K2Go admin user (k2goadmin) is present, even if we cannot authenticate as it. */
    adminExists: boolean;
    /** We can authenticate as the K2Go admin with the credential we know (credentials.ts). */
    adminAuthenticable: boolean;
    /** Repo names under the org (empty when none, or when we cannot read them). */
    repos: string[];
    /**
     * K2Go can administer the forge: either we authenticate as the admin, or the admin does not
     * exist yet and the seed can create it. Blocked only when the admin EXISTS but we cannot
     * authenticate (its password was changed): we must not guess or touch a forge we do not control.
     */
    manageable: boolean;
}

function basicAuth(user: string, pass: string): string {
    return 'Basic ' + Buffer.from(`${user}:${pass}`).toString('base64');
}

async function getJson(path: string, timeoutMs: number, headers: Record<string, string> = {}): Promise<Response> {
    return fetch(`${API}${path}`, { headers: { Accept: 'application/json', ...headers }, signal: AbortSignal.timeout(timeoutMs) });
}

/** Is the K2Go admin user present? A public question, with no password check. null = could not tell. */
export async function forgejoAdminExists(): Promise<boolean | null> {
    try {
        const r = await getJson(`/users/${encodeURIComponent(getCredential('forgejo').username)}`, PAGE_TIMEOUT_MS);
        return r.status >= 500 ? null : r.status === 200;
    } catch { return null; }
}

/**
 * Probe the box Forgejo read-only. Never throws. One authenticated request answers everything,
 * because each one costs a password hash (9 s on a slow phone): 200 = signed in, with the repos;
 * 404 = signed in, and the seed did not create the org yet; 401 or 403 = refused. No answer, or a
 * server error, says nothing about the password, so it is never read as a refusal (K2GO-671).
 */
export async function forgejoStatus(): Promise<ForgejoStatus> {
    const unknown: ForgejoStatus = { reachable: false, adminExists: false, adminAuthenticable: false, repos: [], manageable: false };
    const cred = getCredential('forgejo');
    let status: number;
    let repos: string[] = [];
    try {
        const r = await getJson(`/orgs/${encodeURIComponent(ORG)}/repos?limit=50`, SIGN_IN_TIMEOUT_MS,
            { Authorization: basicAuth(cred.username, cred.password) });
        status = r.status;
        if (status === 200) {
            const body = await r.json();
            if (Array.isArray(body)) {
                repos = body.map((x: any) => (x && typeof x.name === 'string' ? x.name : '')).filter((n: string) => n.length > 0);
            }
        }
    } catch { return unknown; }

    if (status === 200 || status === 404) {
        return { reachable: true, adminExists: true, adminAuthenticable: true, repos, manageable: true };
    }
    if (status !== 401 && status !== 403) return unknown;

    const adminExists = await forgejoAdminExists();
    if (adminExists === null) return unknown;
    return { reachable: true, adminExists, adminAuthenticable: false, repos: [], manageable: !adminExists };
}
