// Browser-facing routes: Google sign-in for Claude (OAuth), the phone link page, and the
// upload endpoint the app posts to. Based on cloudflare/ai demos/remote-mcp-google-oauth (MIT).
import type { AuthRequest, OAuthHelpers } from "@cloudflare/workers-oauth-provider";
import { Hono } from "hono";
import { checkUploadToken, createUploadToken, saveDays, UploadSchema } from "./health";
import {
	addApprovedClient,
	bindStateToSession,
	createOAuthState,
	generateCSRFProtection,
	isClientApproved,
	OAuthError,
	renderApprovalDialog,
	sanitizeText,
	validateCSRFToken,
	validateOAuthState,
} from "./workers-oauth-utils";

export type Props = { name: string; email: string };

type LinkRequest = { link: true };

const app = new Hono<{ Bindings: Env & { OAUTH_PROVIDER: OAuthHelpers } }>();

function page(title: string, body: string, status = 200, headers: Record<string, string> = {}) {
	const html = `<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${title}</title><style>
body{font-family:system-ui,sans-serif;background:#f2f2ef;color:#111;margin:0;padding:32px 20px;max-width:560px;margin:auto}
h1{font-family:ui-monospace,monospace;font-size:20px;letter-spacing:.5px}.card{background:#fff;border:1px solid #ddd;border-radius:16px;padding:20px}
a.btn{display:inline-block;background:#d71921;color:#fff;padding:14px 20px;border-radius:999px;text-decoration:none;font-weight:600}
code{word-break:break-all;background:#eee;padding:2px 4px;border-radius:4px}p{line-height:1.5}</style></head>
<body><h1>CMF COMPANION · CLAUDE</h1><div class="card">${body}</div></body></html>`;
	return new Response(html, { status, headers: { "content-type": "text/html; charset=utf-8", ...headers } });
}

function allowed(env: Env, email: string, verified: boolean): boolean {
	const list = (env.ALLOWED_EMAILS ?? "")
		.split(",")
		.map((e) => e.trim().toLowerCase())
		.filter(Boolean);
	return verified && list.length > 0 && list.includes(email.toLowerCase());
}

app.get("/", (c) =>
	page(
		"CMF Companion connector",
		`<p>This is a private Claude connector for one person's CMF watch data.</p>
<p>In Claude, add a custom connector with this URL:<br><code>${sanitizeText(new URL("/mcp", c.req.url).href)}</code></p>
<p>To link the phone app, open <a href="/link">/link</a> on the phone.</p>`,
	),
);

// ---- Claude (MCP client) sign-in -------------------------------------------------------

app.get("/authorize", async (c) => {
	const oauthReqInfo = await c.env.OAUTH_PROVIDER.parseAuthRequest(c.req.raw);
	const { clientId } = oauthReqInfo;
	if (!clientId) return c.text("Invalid request", 400);

	if (await isClientApproved(c.req.raw, clientId, c.env.COOKIE_ENCRYPTION_KEY)) {
		const { stateToken } = await createOAuthState(oauthReqInfo, c.env.OAUTH_KV);
		const { setCookie } = await bindStateToSession(stateToken);
		return redirectToGoogle(c.req.raw, c.env, stateToken, { "Set-Cookie": setCookie });
	}

	const { token: csrfToken, setCookie } = generateCSRFProtection();
	return renderApprovalDialog(c.req.raw, {
		client: await c.env.OAUTH_PROVIDER.lookupClient(clientId),
		csrfToken,
		server: {
			name: "CMF Companion",
			description: "Read-only access to your CMF Watch health data (steps, heart rate, sleep, SpO₂, stress).",
		},
		setCookie,
		state: { oauthReqInfo },
	});
});

app.post("/authorize", async (c) => {
	try {
		const formData = await c.req.raw.formData();
		validateCSRFToken(formData, c.req.raw);
		const encodedState = formData.get("state");
		if (!encodedState || typeof encodedState !== "string") return c.text("Missing state", 400);
		let state: { oauthReqInfo?: AuthRequest };
		try {
			state = JSON.parse(atob(encodedState));
		} catch {
			return c.text("Invalid state data", 400);
		}
		if (!state.oauthReqInfo?.clientId) return c.text("Invalid request", 400);

		const approved = await addApprovedClient(c.req.raw, state.oauthReqInfo.clientId, c.env.COOKIE_ENCRYPTION_KEY);
		const { stateToken } = await createOAuthState(state.oauthReqInfo, c.env.OAUTH_KV);
		const { setCookie } = await bindStateToSession(stateToken);
		const headers = new Headers();
		headers.append("Set-Cookie", approved);
		headers.append("Set-Cookie", setCookie);
		return redirectToGoogle(c.req.raw, c.env, stateToken, Object.fromEntries(headers));
	} catch (error: any) {
		if (error instanceof OAuthError) return error.toResponse();
		return c.text("Internal server error", 500);
	}
});

// ---- Phone link: sign in with Google, get an upload token handed to the app ------------

app.get("/link", async (c) => {
	const { stateToken } = await createOAuthState({ link: true } as unknown as AuthRequest, c.env.OAUTH_KV);
	const { setCookie } = await bindStateToSession(stateToken);
	return redirectToGoogle(c.req.raw, c.env, stateToken, { "Set-Cookie": setCookie });
});

function redirectToGoogle(request: Request, env: Env, state: string, headers: Record<string, string> = {}) {
	const url = new URL("https://accounts.google.com/o/oauth2/v2/auth");
	url.searchParams.set("client_id", env.GOOGLE_CLIENT_ID);
	url.searchParams.set("redirect_uri", new URL("/callback", request.url).href);
	url.searchParams.set("scope", "openid email profile");
	url.searchParams.set("response_type", "code");
	url.searchParams.set("prompt", "select_account");
	url.searchParams.set("state", state);
	return new Response(null, { status: 302, headers: { ...headers, location: url.href } });
}

app.get("/callback", async (c) => {
	let info: AuthRequest | LinkRequest;
	let clearCookie: string;
	try {
		const r = await validateOAuthState(c.req.raw, c.env.OAUTH_KV);
		info = r.oauthReqInfo as AuthRequest | LinkRequest;
		clearCookie = r.clearCookie;
	} catch (error: any) {
		if (error instanceof OAuthError) return error.toResponse();
		return c.text("Internal server error", 500);
	}
	const code = c.req.query("code");
	if (!code) return c.text("Missing code", 400);

	const tokenResp = await fetch("https://oauth2.googleapis.com/token", {
		method: "POST",
		headers: { "Content-Type": "application/x-www-form-urlencoded" },
		body: new URLSearchParams({
			client_id: c.env.GOOGLE_CLIENT_ID,
			client_secret: c.env.GOOGLE_CLIENT_SECRET,
			code,
			grant_type: "authorization_code",
			redirect_uri: new URL("/callback", c.req.url).href,
		}).toString(),
	});
	if (!tokenResp.ok) return c.text("Google sign-in failed", 502);
	const { access_token } = (await tokenResp.json()) as { access_token?: string };
	if (!access_token) return c.text("Google sign-in failed", 502);

	const userResp = await fetch("https://www.googleapis.com/oauth2/v2/userinfo", {
		headers: { Authorization: `Bearer ${access_token}` },
	});
	if (!userResp.ok) return c.text("Could not read Google profile", 502);
	const user = (await userResp.json()) as { id: string; name?: string; email: string; verified_email?: boolean };

	if (!allowed(c.env, user.email, user.verified_email === true)) {
		return page("Not allowed", `<p>${sanitizeText(user.email)} is not allowed to use this connector.</p>`, 403, {
			"Set-Cookie": clearCookie,
		});
	}

	if ("link" in info && info.link) {
		const token = await createUploadToken(c.env.OAUTH_KV, user.email);
		const server = new URL(c.req.url).origin;
		const deep = `cmfcompanion://link?server=${encodeURIComponent(server)}&token=${token}`;
		return page(
			"Link the app",
			`<p>Signed in as <b>${sanitizeText(user.email)}</b>.</p>
<p><a class="btn" href="${deep}">Open CMF Companion</a></p>
<p>If the button does nothing, copy these into the app's Claude page:<br>
Server: <code>${sanitizeText(server)}</code><br>Token: <code>${token}</code></p>
<p>Keep the token private; it lets someone upload data to your connector.</p>`,
			200,
			{ "Set-Cookie": clearCookie, "Cache-Control": "no-store" },
		);
	}

	const { redirectTo } = await c.env.OAUTH_PROVIDER.completeAuthorization({
		metadata: { label: user.name ?? user.email },
		props: { email: user.email, name: user.name ?? user.email } as Props,
		request: info as AuthRequest,
		scope: (info as AuthRequest).scope,
		userId: user.id,
	});
	return new Response(null, { status: 302, headers: { Location: redirectTo, "Set-Cookie": clearCookie } });
});

// ---- Upload from the phone app ----------------------------------------------------------

app.post("/ingest", async (c) => {
	if (!(await checkUploadToken(c.env.OAUTH_KV, c.req.header("Authorization") ?? null))) {
		return c.json({ error: "unauthorized" }, 401);
	}
	const len = Number(c.req.header("Content-Length") ?? "0");
	if (len > 2_000_000) return c.json({ error: "too large" }, 413);
	let body: unknown;
	try {
		body = await c.req.json();
	} catch {
		return c.json({ error: "invalid json" }, 400);
	}
	const parsed = UploadSchema.safeParse(body);
	if (!parsed.success) return c.json({ error: "invalid data", detail: parsed.error.issues.slice(0, 5) }, 400);
	await saveDays(c.env.OAUTH_KV, parsed.data.days, parsed.data.device);
	return c.json({ ok: true, saved: parsed.data.days.length });
});

export { app as GoogleHandler };
