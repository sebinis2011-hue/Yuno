import { createClient } from "npm:@supabase/supabase-js@2.120.0";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type, x-yuno-install-id",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
  "Content-Type": "application/json; charset=utf-8",
};

const VIDEO_ID = /^[A-Za-z0-9_-]{11}$/;
const INSTALL_ID = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const CATEGORIES = new Set(["sponsor", "selfpromo", "interaction", "intro", "outro", "preview", "music_offtopic", "filler"]);
const REPORT_REASONS = new Set(["incorrect_timing", "wrong_category", "not_sponsor", "abuse", "other"]);
const encoder = new TextEncoder();

class BadRequest extends Error {}

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: corsHeaders });
}

function keyFromEnv(name: string): string {
  const raw = Deno.env.get(name);
  if (!raw) throw new Error(`Missing ${name}`);
  const parsed = JSON.parse(raw);
  const value = parsed.default;
  if (typeof value !== "string" || value.length < 20) throw new Error(`Invalid ${name}`);
  return value;
}

const supabaseUrl = Deno.env.get("SUPABASE_URL");
if (!supabaseUrl) throw new Error("Missing SUPABASE_URL");
const publishableKey = keyFromEnv("SUPABASE_PUBLISHABLE_KEYS");
const secretKey = keyFromEnv("SUPABASE_SECRET_KEYS");
const admin = createClient(supabaseUrl, secretKey, {
  auth: { persistSession: false, autoRefreshToken: false },
});

async function hmac(value: string): Promise<string> {
  const cryptoKey = await crypto.subtle.importKey(
    "raw",
    encoder.encode(secretKey),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const signature = await crypto.subtle.sign("HMAC", cryptoKey, encoder.encode(value));
  return Array.from(new Uint8Array(signature), (byte) => byte.toString(16).padStart(2, "0")).join("");
}

async function identity(req: Request) {
  const installId = req.headers.get("x-yuno-install-id")?.trim() ?? "";
  if (!INSTALL_ID.test(installId)) throw new BadRequest("A valid x-yuno-install-id UUID is required");
  // Prefer the address supplied by the trusted Cloudflare edge, not a client-supplied
  // first X-Forwarded-For value, which can be spoofed by direct callers.
  const ip = req.headers.get("cf-connecting-ip")?.trim() ||
    req.headers.get("x-forwarded-for")?.split(",").at(-1)?.trim() ||
    "unknown";
  return {
    deviceHash: await hmac(`device:${installId}`),
    ipHash: await hmac(`ip:${ip}`),
  };
}

async function consumeLimit(bucket: string, action: string, limit: number, seconds: number) {
  const { data, error } = await admin.rpc("yuno_consume_rate_limit", {
    p_bucket_key: bucket,
    p_action: action,
    p_limit: limit,
    p_window_seconds: seconds,
  });
  if (error) throw new Error("Rate-limit service unavailable");
  return data === true;
}

async function rateLimit(req: Request, action: "list" | "submit" | "vote" | "report") {
  const ids = await identity(req);
  const limits = {
    list: { device: 90, ip: 360, seconds: 60 },
    submit: { device: 5, ip: 24, seconds: 3600 },
    vote: { device: 40, ip: 180, seconds: 3600 },
    report: { device: 8, ip: 40, seconds: 3600 },
  }[action];
  const deviceAllowed = await consumeLimit(ids.deviceHash, action, limits.device, limits.seconds);
  const ipAllowed = await consumeLimit(ids.ipHash, `${action}_ip`, limits.ip, limits.seconds);
  return { ...ids, allowed: deviceAllowed && ipAllowed };
}

function validSegmentInput(body: Record<string, unknown>) {
  const videoId = typeof body.videoId === "string" ? body.videoId.trim() : "";
  const category = typeof body.category === "string" ? body.category : "";
  const startMs = Number(body.startMs);
  const endMs = Number(body.endMs);
  return VIDEO_ID.test(videoId) &&
    CATEGORIES.has(category) &&
    Number.isSafeInteger(startMs) &&
    Number.isSafeInteger(endMs) &&
    startMs >= 0 &&
    endMs > startMs &&
    endMs - startMs <= 900_000
    ? { videoId, category, startMs, endMs }
    : null;
}

async function listSegments(videoId: string) {
  const { data: segments, error } = await admin
    .from("yuno_community_segments")
    .select("id,video_id,category,start_ms,end_ms,created_at")
    .eq("video_id", videoId)
    .eq("status", "approved")
    .order("start_ms", { ascending: true })
    .limit(200);
  if (error) throw error;
  if (!segments?.length) return [];
  const ids = segments.map((segment) => segment.id);
  const { data: votes, error: votesError } = await admin
    .from("yuno_segment_votes")
    .select("segment_id,vote")
    .in("segment_id", ids)
    .limit(10_000);
  if (votesError) throw votesError;
  const totals = new Map<string, { up: number; down: number }>();
  for (const vote of votes ?? []) {
    const total = totals.get(vote.segment_id) ?? { up: 0, down: 0 };
    if (vote.vote === 1) total.up++;
    if (vote.vote === -1) total.down++;
    totals.set(vote.segment_id, total);
  }
  return segments.map((segment) => {
    const total = totals.get(segment.id) ?? { up: 0, down: 0 };
    return {
      id: segment.id,
      videoId: segment.video_id,
      category: segment.category,
      startMs: segment.start_ms,
      endMs: segment.end_ms,
      votesUp: total.up,
      votesDown: total.down,
    };
  });
}

async function submitSegment(body: Record<string, unknown>, submitterHash: string, submitterIpHash: string) {
  const input = validSegmentInput(body);
  if (!input) return json({ error: "Invalid segment data" }, 400);

  const lowStart = Math.max(0, input.startMs - 2_000);
  const highStart = input.startMs + 2_000;
  const lowEnd = Math.max(0, input.endMs - 2_000);
  const highEnd = input.endMs + 2_000;

  const { data: nearby, error: nearbyError } = await admin
    .from("yuno_community_segments")
    .select("id,status")
    .eq("video_id", input.videoId)
    .eq("category", input.category)
    .in("status", ["pending", "approved"])
    .gte("start_ms", lowStart)
    .lte("start_ms", highStart)
    .gte("end_ms", lowEnd)
    .lte("end_ms", highEnd)
    .limit(1)
    .maybeSingle();
  if (nearbyError) throw nearbyError;

  let segment = nearby;
  if (!segment) {
    const { data: created, error: createError } = await admin
      .from("yuno_community_segments")
      .insert({
        video_id: input.videoId,
        category: input.category,
        start_ms: input.startMs,
        end_ms: input.endMs,
        submitter_hash: submitterHash,
        status: "pending",
      })
      .select("id,status")
      .single();
    if (createError) {
      if (createError.code !== "23505") throw createError;
      const { data: retry, error: retryError } = await admin
        .from("yuno_community_segments")
        .select("id,status")
        .eq("video_id", input.videoId)
        .eq("category", input.category)
        .eq("start_ms", input.startMs)
        .eq("end_ms", input.endMs)
        .in("status", ["pending", "approved"])
        .limit(1)
        .maybeSingle();
      if (retryError || !retry) throw retryError ?? createError;
      segment = retry;
    } else {
      segment = created;
    }
  }

  const { error: confirmationError } = await admin
    .from("yuno_segment_confirmations")
    .insert({
      segment_id: segment.id,
      contributor_hash: submitterHash,
      contributor_ip_hash: submitterIpHash,
    });
  if (confirmationError && confirmationError.code !== "23505") throw confirmationError;

  const { count, error: countError } = await admin
    .from("yuno_segment_confirmations")
    .select("contributor_ip_hash", { count: "exact", head: true })
    .eq("segment_id", segment.id);
  if (countError) throw countError;

  let status = segment.status;
  if ((count ?? 0) >= 2 && status === "pending") {
    const { data: updated, error: updateError } = await admin
      .from("yuno_community_segments")
      .update({ status: "approved", updated_at: new Date().toISOString() })
      .eq("id", segment.id)
      .eq("status", "pending")
      .select("status")
      .single();
    if (updateError) throw updateError;
    status = updated.status;
  }

  return json({ id: segment.id, status, independentConfirmations: count ?? 0 });
}

async function voteSegment(body: Record<string, unknown>, voterHash: string) {
  const segmentId = typeof body.segmentId === "string" ? body.segmentId : "";
  const vote = Number(body.vote);
  if (!UUID.test(segmentId) || ![-1, 1].includes(vote)) {
    return json({ error: "Invalid vote" }, 400);
  }
  const { data: segment, error: segmentError } = await admin
    .from("yuno_community_segments")
    .select("id")
    .eq("id", segmentId)
    .eq("status", "approved")
    .maybeSingle();
  if (segmentError) throw segmentError;
  if (!segment) return json({ error: "Segment not found" }, 404);

  const { error } = await admin
    .from("yuno_segment_votes")
    .upsert(
      { segment_id: segmentId, voter_hash: voterHash, vote, updated_at: new Date().toISOString() },
      { onConflict: "segment_id,voter_hash" },
    );
  if (error) throw error;

  const { data: votes, error: countError } = await admin
    .from("yuno_segment_votes")
    .select("vote")
    .eq("segment_id", segmentId)
    .limit(10_000);
  if (countError) throw countError;
  const votesUp = (votes ?? []).filter((item) => item.vote === 1).length;
  const votesDown = (votes ?? []).filter((item) => item.vote === -1).length;
  return json({ segmentId, votesUp, votesDown });
}

async function reportSegment(body: Record<string, unknown>, reporterHash: string, reporterIpHash: string) {
  const segmentId = typeof body.segmentId === "string" ? body.segmentId : "";
  const reason = typeof body.reason === "string" ? body.reason : "";
  const details = typeof body.details === "string" ? body.details.trim().slice(0, 500) : "";
  if (!UUID.test(segmentId) || !REPORT_REASONS.has(reason)) {
    return json({ error: "Invalid report" }, 400);
  }
  const { data: segment, error: segmentError } = await admin
    .from("yuno_community_segments")
    .select("id,status")
    .eq("id", segmentId)
    .eq("status", "approved")
    .maybeSingle();
  if (segmentError) throw segmentError;
  if (!segment) return json({ error: "Segment not found" }, 404);

  const { error } = await admin
    .from("yuno_segment_reports")
    .insert({
      segment_id: segmentId,
      reporter_hash: reporterHash,
      reporter_ip_hash: reporterIpHash,
      reason,
      details,
    });
  if (error && error.code !== "23505") throw error;

  const { count, error: countError } = await admin
    .from("yuno_segment_reports")
    .select("reporter_ip_hash", { count: "exact", head: true })
    .eq("segment_id", segmentId);
  if (countError) throw countError;

  let status = segment.status;
  if ((count ?? 0) >= 3) {
    const { error: hideError } = await admin
      .from("yuno_community_segments")
      .update({ status: "hidden", updated_at: new Date().toISOString() })
      .eq("id", segmentId)
      .eq("status", "approved");
    if (hideError) throw hideError;
    status = "hidden";
  }
  return json({ segmentId, reports: count ?? 0, status });
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method === "GET") return json({ service: "yuno-community-segments", status: "ok", version: 1 });
  if (req.method !== "POST") return json({ error: "Method not allowed" }, 405);
  if (req.headers.get("apikey") !== publishableKey) return json({ error: "Unauthorized" }, 401);

  let rawBody: string;
  try {
    rawBody = await req.text();
  } catch {
    return json({ error: "Invalid request body" }, 400);
  }
  if (encoder.encode(rawBody).byteLength > 16_384) return json({ error: "Request too large" }, 413);

  let body: Record<string, unknown>;
  try {
    const parsed = JSON.parse(rawBody);
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) return json({ error: "Invalid JSON body" }, 400);
    body = parsed as Record<string, unknown>;
  } catch {
    return json({ error: "Invalid JSON body" }, 400);
  }

  const action = typeof body.action === "string" ? body.action : "";
  if (!["list", "submit", "vote", "report"].includes(action)) return json({ error: "Unknown action" }, 400);

  try {
    const identity = await rateLimit(req, action as "list" | "submit" | "vote" | "report");
    if (!identity.allowed) return json({ error: "Rate limit exceeded" }, 429);

    if (action === "list") {
      const videoId = typeof body.videoId === "string" ? body.videoId.trim() : "";
      if (!VIDEO_ID.test(videoId)) return json({ error: "Invalid video ID" }, 400);
      return json({ segments: await listSegments(videoId) });
    }
    if (action === "submit") return await submitSegment(body, identity.deviceHash, identity.ipHash);
    if (action === "vote") return await voteSegment(body, identity.deviceHash);
    return await reportSegment(body, identity.deviceHash, identity.ipHash);
  } catch (error) {
    if (error instanceof BadRequest) return json({ error: error.message }, 400);
    console.error("yuno-community-segments request failed", error);
    return json({ error: "Community service temporarily unavailable" }, 503);
  }
});
