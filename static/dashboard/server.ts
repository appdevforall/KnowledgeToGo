import express from 'express';
import http from 'http';
import helmet from 'helmet';

// ADFA-4838: durable REST job engine. Importing the runner modules registers them with
// the shared JobManager; the router (routes.ts) exposes them over the REST API.
import { jobs } from './sockets/jobs';
import { moveLegacyPartials } from './sockets/kiwix.partials';
import './sockets/kiwix.exec';
import './sockets/maps.exec';
import './sockets/maps-base.exec';
import './sockets/books.exec';
import './sockets/kolibri.exec';
import './sockets/code_assets.exec';   // K2GO-443: build-assets runner (aria2 job engine)
import './sockets/phyphox.exec';       // K2GO-668: phyphox "Update APK" runner (fetch_phyphox.py)
import './sockets/code_addons.exec';   // K2GO-443: add-ons gallery runner (aria2 job engine)
import './sockets/forgejo.exec';        // K2GO-443: forgejo repo-refresh runner (git, per-repo progress)
import './sockets/forgejo-bin.exec';    // K2GO-593: forgejo binary download before the module install
import { apiRouter } from './routes';
import { startServiceHeal } from './sockets/service-heal';
import { startLogRotation, stopLogRotation } from './sockets/log-rotate';
import { applyPrivacyDefaultsOnce, PRIVACY_DEFAULTS_MARKER, PRIVACY_SWITCHES } from './sockets/privacy';
import { applyLogLessOnce, LOG_LESS_MARKER, LOG_LESS_TARGETS, LOG_PURGE_MARKER, purgeOldLogsOnce } from './sockets/log-less';

// K2GO-559: one-time privacy defaults, before the API answers. Only the live service runs it: the
// rebuild's staged smoke instance sets PORT and must not change the box (tools/rebuild-dashboard.sh).
if (process.env.PORT === undefined) {
    // K2GO-678: stopped ZIM downloads of the old layout leave the library before the job engine
    // resumes them (reconcileOnBoot), so a resume continues them in the partial folder.
    try {
        const moved = moveLegacyPartials();
        if (moved.length) console.log(`[kiwix] stopped downloads moved to the partial folder: ${moved.join(', ')}`);
    } catch (e) {
        console.error('[kiwix] partial folder move failed', e);
    }
    try {
        const r = applyPrivacyDefaultsOnce(PRIVACY_SWITCHES, PRIVACY_DEFAULTS_MARKER);
        if (r.ran) console.log(`[privacy] defaults applied once; turned off (pending: restarted at the next app open): ${r.changed.join(', ') || 'none'}`);
    } catch (e) {
        console.error('[privacy] one-time defaults failed; retry at next start', e);
    }
    try {
        const r = applyLogLessOnce(LOG_LESS_TARGETS, LOG_LESS_MARKER);
        if (r.ran) console.log(`[log-less] applied once; changed (applies at the service restart): ${r.changed.join(', ') || 'none'}`);
        const p = purgeOldLogsOnce(LOG_LESS_MARKER, LOG_PURGE_MARKER);
        if (p.ran) console.log(`[log-less] old logs removed: ${p.purged.join(', ') || 'none'}; waiting for a restart: ${p.waiting.join(', ') || 'none'}`);
    } catch (e) {
        console.error('[log-less] one-time step failed; retry at next start', e);
    }
}

const app = express();
const server = http.createServer(app);

// Security headers. No TLS on the box; nginx fronts us on loopback.
app.use(helmet({
    hsts: false,
    contentSecurityPolicy: false,
}));

// ADFA-4933: this process is now a headless REST core. The legacy web dashboard UI
// (EJS views + socket.io) was retired — the app talks to us over REST only. Internally
// the router stays mounted at /api; nginx exposes it on the box under /k2go-api.
app.use(express.json());
app.use('/api', apiRouter);

// ADFA-5011: PORT is env-overridable so a staged build can be smoke-tested on a temp port
// (e.g. 4010) before it is swapped live on 4000 — see tools/rebuild-dashboard.sh.
const PORT = Number(process.env.PORT) || 4000;
// ADFA-4839/4933: bind to loopback only. nginx (localhost) proxies /k2go-api to us;
// there is no reason to expose :4000 on the device's network interfaces.
server.listen(PORT, '127.0.0.1', () => {
    console.log(`===========================================`);
    console.log(`K2Go REST core active on port ${PORT}`);
    console.log(`===========================================`);
    // ADFA-4838: resume any content jobs that were mid-flight before a restart.
    try { jobs.reconcileOnBoot(); } catch (e) { console.error('[jobs] reconcile failed', e); }
    // ADFA-5343 (ADR-5343a §10): the box heals its own content-service tree in-proot.
    try { startServiceHeal(); } catch (e) { console.error('[service-heal] start failed', e); }
    // K2GO-386 (ADR-386 §4): proot has no cron — dash-node triggers logrotate on a timer so the
    // K2Go-owned rotation config (installed at deploy time) actually runs (no rotation at boot;
    // first pass at +10 min).
    try { startLogRotation(); } catch (e) { console.error('[log-rotate] start failed', e); }
});

// ==========================================
// Graceful Shutdown
// ==========================================
const gracefulShutdown = (signal: string) => {
    console.log(`\n[System] Received ${signal}. Starting graceful shutdown...`);

    // K2GO-386: clear the log-rotation timer (who starts it: startLogRotation; who clears it: here).
    try { stopLogRotation(); } catch (e) { console.error('[log-rotate] stop failed', e); }

    server.close(() => {
        console.log('[System] HTTP server closed. No longer accepting connections.');
        console.log('[System] Cleanup complete. Exiting safely.');
        process.exit(0);
    });

    setTimeout(() => {
        console.error('[System] Could not close connections in time. Forcing shutdown.');
        process.exit(1);
    }, 5000);
};

process.on('SIGTERM', () => gracefulShutdown('SIGTERM'));
process.on('SIGINT', () => gracefulShutdown('SIGINT'));
