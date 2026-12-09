// CMF Companion Claude connector: a remote MCP server (Streamable HTTP at /mcp) protected by
// OAuth. Claude signs in with Google; only ALLOWED_EMAILS get in. Tools are read-only.
import { env } from "cloudflare:workers";
import OAuthProvider from "@cloudflare/workers-oauth-provider";
import { McpServer } from "@modelcontextprotocol/server";
import { createMcpHandler } from "agents/mcp/server";
import { z } from "zod";
import { GoogleHandler } from "./google-handler";
import { type Day, getDay, getMeta, getRange } from "./health";

const NOTE =
	"Data from a CMF Watch Pro 2 via the open-source CMF Companion app. Wellness data, not medical; " +
	"distance/calorie units are as the watch reports them, and sleep stage codes are raw watch values.";

const text = (value: unknown) => ({ content: [{ type: "text" as const, text: JSON.stringify(value, null, 1) }] });

function brief(d: Day) {
	return {
		date: d.date,
		steps: d.steps ?? null,
		calories: d.calories ?? null,
		hr_avg: d.heart?.avg ?? null,
		hr_min: d.heart?.min ?? null,
		hr_max: d.heart?.max ?? null,
		resting_hr: d.heart?.resting ?? null,
		stress_avg: d.stress?.avg ?? null,
		spo2_avg: d.spo2?.avg ?? null,
		sleep_hours: d.sleep?.length ? Math.round(d.sleep.reduce((s, x) => s + x.hours, 0) * 10) / 10 : null,
	};
}

const METRICS = ["steps", "calories", "hr_avg", "resting_hr", "stress_avg", "spo2_avg", "sleep_hours"] as const;

async function latestDate(): Promise<string | null> {
	const meta = await getMeta(env.OAUTH_KV);
	return meta.dates.at(-1) ?? null;
}

function createServer() {
	const server = new McpServer({ name: "CMF Companion", version: "0.1.0" });
	const kv = env.OAUTH_KV;
	const date = z.string().regex(/^\d{4}-\d{2}-\d{2}$/).describe("Date as YYYY-MM-DD");

	server.registerTool(
		"data_status",
		{
			description: "When the watch data was last uploaded and which dates are available. Call this first.",
			inputSchema: z.object({}),
			annotations: { readOnlyHint: true },
		},
		async () => {
			const meta = await getMeta(kv);
			return text({
				last_upload: meta.lastUpload,
				days_available: meta.dates.length,
				first_date: meta.dates[0] ?? null,
				last_date: meta.dates.at(-1) ?? null,
				note: NOTE,
			});
		},
	);

	server.registerTool(
		"get_overview",
		{
			description:
				"Daily summary rows (steps, calories, heart rate, resting HR, stress, SpO2, sleep hours) for the last N days ending at end_date (defaults to the latest uploaded day).",
			inputSchema: z.object({
				days: z.number().int().min(1).max(90).default(7),
				end_date: date.optional(),
			}),
			annotations: { readOnlyHint: true },
		},
		async ({ days, end_date }) => {
			const end = end_date ?? (await latestDate());
			if (!end) return text({ error: "No data uploaded yet. Open the CMF Companion app and sync." });
			const rows = (await getRange(kv, end, days)).map(brief);
			return text({ end_date: end, days: rows, note: NOTE });
		},
	);

	server.registerTool(
		"get_day",
		{
			description:
				"Full detail for one day: totals, heart rate / stress / SpO2 hourly averages ([hour, value] pairs, local time), and sleep sessions with minutes per stage code.",
			inputSchema: z.object({ date: date.optional() }),
			annotations: { readOnlyHint: true },
		},
		async ({ date: d }) => {
			const day = d ?? (await latestDate());
			if (!day) return text({ error: "No data uploaded yet." });
			const data = await getDay(kv, day);
			return text(data ?? { error: `No data for ${day}.` });
		},
	);

	server.registerTool(
		"get_sleep",
		{
			description: "Sleep sessions (start, end, hours, minutes per raw stage code) for the last N days.",
			inputSchema: z.object({ days: z.number().int().min(1).max(60).default(7), end_date: date.optional() }),
			annotations: { readOnlyHint: true },
		},
		async ({ days, end_date }) => {
			const end = end_date ?? (await latestDate());
			if (!end) return text({ error: "No data uploaded yet." });
			const rows = (await getRange(kv, end, days)).map((d) => ({ date: d.date, sleep: d.sleep ?? [] }));
			return text({ days: rows, note: NOTE });
		},
	);

	server.registerTool(
		"get_workouts",
		{
			description:
				"Workouts (runs, walks, rides, ...) for the last N days: type, start, end, minutes, distance km, calories, steps, average heart rate, pace per km, minutes in each heart-rate zone (warm-up, fat burn, aerobic, anaerobic, maximum) and training load.",
			inputSchema: z.object({ days: z.number().int().min(1).max(90).default(14), end_date: date.optional() }),
			annotations: { readOnlyHint: true },
		},
		async ({ days, end_date }) => {
			const end = end_date ?? (await latestDate());
			if (!end) return text({ error: "No data uploaded yet." });
			const rows = (await getRange(kv, end, days)).flatMap((d) => (d.workoutList ?? []).map((w) => ({ date: d.date, ...w })));
			return text({ workouts: rows, count: rows.length, note: NOTE });
		},
	);

	server.registerTool(
		"get_trend",
		{
			description: "One metric per day over a period, with average, min and max, to spot trends.",
			inputSchema: z.object({
				metric: z.enum(METRICS),
				days: z.number().int().min(2).max(90).default(30),
				end_date: date.optional(),
			}),
			annotations: { readOnlyHint: true },
		},
		async ({ metric, days, end_date }) => {
			const end = end_date ?? (await latestDate());
			if (!end) return text({ error: "No data uploaded yet." });
			const series = (await getRange(kv, end, days)).map((d) => ({ date: d.date, value: brief(d)[metric] }));
			const values = series.map((s) => s.value).filter((v): v is number => typeof v === "number");
			const stats = values.length
				? {
						avg: Math.round((values.reduce((a, b) => a + b, 0) / values.length) * 10) / 10,
						min: Math.min(...values),
						max: Math.max(...values),
						days_with_data: values.length,
					}
				: { days_with_data: 0 };
			return text({ metric, series, stats });
		},
	);

	return server;
}

const mcpHandler = createMcpHandler(createServer);

export default new OAuthProvider<Env>({
	apiHandler: {
		fetch(request: Request, env: Env, ctx: ExecutionContext) {
			return mcpHandler(request, env, ctx);
		},
	},
	apiRoute: "/mcp",
	authorizeEndpoint: "/authorize",
	clientRegistrationEndpoint: "/register",
	defaultHandler: GoogleHandler as any,
	tokenEndpoint: "/token",
	resourceMetadata: { resource: env.MCP_RESOURCE },
});
