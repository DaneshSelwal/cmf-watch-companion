// Storage for the health data the phone app uploads. One KV entry per day, overwritten on
// every upload, so re-sending a day is harmless. Only aggregates are stored: daily totals,
// hourly averages and sleep sessions; never raw minute samples or GPS.
import { z } from "zod";

const hourly = z.array(z.tuple([z.number().int().min(0).max(23), z.number()])).max(24);

export const DaySchema = z.object({
	date: z.string().regex(/^\d{4}-\d{2}-\d{2}$/),
	timezone: z.string().max(64).optional(),
	steps: z.number().int().nullable().optional(),
	calories: z.number().int().nullable().optional(),
	distance: z.number().int().nullable().optional(),
	heart: z
		.object({
			min: z.number().nullable(),
			max: z.number().nullable(),
			avg: z.number().nullable(),
			samples: z.number().int(),
			resting: z.number().nullable().optional(),
			hourly: hourly.optional(),
		})
		.optional(),
	stress: z.object({ avg: z.number().nullable(), max: z.number().nullable(), hourly: hourly.optional() }).optional(),
	spo2: z.object({ avg: z.number().nullable(), min: z.number().nullable(), hourly: hourly.optional() }).optional(),
	sleep: z
		.array(
			z.object({
				start: z.string().max(40),
				end: z.string().max(40),
				hours: z.number(),
				stageMinutes: z.record(z.string().max(8), z.number()).optional(),
			}),
		)
		.max(10)
		.optional(),
	workouts: z.number().int().optional(),
	workoutList: z
		.array(
			z.object({
				type: z.string().max(40),
				start: z.string().max(40),
				end: z.string().max(40),
				minutes: z.number(),
				distanceKm: z.number().nullable().optional(),
				calories: z.number().nullable().optional(),
				steps: z.number().nullable().optional(),
				avgHr: z.number().nullable().optional(),
				pacePerKm: z.string().max(12).nullable().optional(),
				zoneMinutes: z.array(z.number()).max(5).optional(),
				trainingLoad: z.number().nullable().optional(),
			}),
		)
		.max(20)
		.optional(),
});
export type Day = z.infer<typeof DaySchema>;

export const UploadSchema = z.object({
	device: z.string().max(64).optional(),
	days: z.array(DaySchema).min(1).max(100),
});

const DAY = "health:day:";
const META = "health:meta";
const TOKEN = "health:token:";

export async function sha256Hex(text: string): Promise<string> {
	const buf = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
	return [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

/** Creates an upload token for the phone; only its hash is stored. */
export async function createUploadToken(kv: KVNamespace, email: string): Promise<string> {
	const bytes = crypto.getRandomValues(new Uint8Array(32));
	const token = "cmf_" + [...bytes].map((b) => b.toString(16).padStart(2, "0")).join("");
	await kv.put(TOKEN + (await sha256Hex(token)), JSON.stringify({ email, created: new Date().toISOString() }));
	return token;
}

export async function checkUploadToken(kv: KVNamespace, header: string | null): Promise<boolean> {
	const m = header?.match(/^Bearer (cmf_[0-9a-f]{64})$/);
	if (!m) return false;
	return (await kv.get(TOKEN + (await sha256Hex(m[1])))) !== null;
}

export async function saveDays(kv: KVNamespace, days: Day[], device?: string): Promise<void> {
	await Promise.all(days.map((d) => kv.put(DAY + d.date, JSON.stringify(d))));
	const meta = await getMeta(kv);
	const dates = new Set([...meta.dates, ...days.map((d) => d.date)]);
	await kv.put(
		META,
		JSON.stringify({ lastUpload: new Date().toISOString(), device: device ?? meta.device, dates: [...dates].sort() }),
	);
}

export type Meta = { lastUpload: string | null; device?: string; dates: string[] };

export async function getMeta(kv: KVNamespace): Promise<Meta> {
	const raw = await kv.get(META);
	return raw ? (JSON.parse(raw) as Meta) : { lastUpload: null, dates: [] };
}

export async function getDay(kv: KVNamespace, date: string): Promise<Day | null> {
	const raw = await kv.get(DAY + date);
	return raw ? (JSON.parse(raw) as Day) : null;
}

/** Days ending at `end` (inclusive, newest last). Missing days are skipped. */
export async function getRange(kv: KVNamespace, end: string, count: number): Promise<Day[]> {
	const dates: string[] = [];
	const t = Date.parse(end + "T00:00:00Z");
	for (let i = count - 1; i >= 0; i--) dates.push(new Date(t - i * 86_400_000).toISOString().slice(0, 10));
	const days = await Promise.all(dates.map((d) => getDay(kv, d)));
	return days.filter((d): d is Day => d !== null);
}
