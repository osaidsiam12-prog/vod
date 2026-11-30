const corsHeaders = (origin, allowedOrigin) => {
  const permitted = !origin || allowedOrigin === "*" || origin === allowedOrigin;
  return {
    "Access-Control-Allow-Origin": permitted ? (allowedOrigin === "*" ? "*" : allowedOrigin) : "null",
    "Access-Control-Allow-Methods": "GET, HEAD, OPTIONS",
    "Access-Control-Allow-Headers": "Authorization, Range, Content-Type",
    "Access-Control-Expose-Headers": "Accept-Ranges, Content-Length, Content-Range, Content-Type",
    "Vary": "Origin"
  };
};

async function getAuthorizedUser(request, env) {
  const authorization = request.headers.get("Authorization") || "";
  if (!authorization.startsWith("Bearer ")) return null;
  const response = await fetch(env.SUPABASE_URL.replace(/\/$/, "") + "/auth/v1/user", {
    headers: {
      "apikey": env.SUPABASE_ANON_KEY,
      "Authorization": authorization
    }
  });
  if (!response.ok) return null;
  return response.json();
}

async function getAsset(assetId, env) {
  const base = env.SUPABASE_URL.replace(/\/$/, "");
  const query = new URLSearchParams({
    select: "id,catalog_item_id,storage_key,content_type,byte_size,is_published",
    id: "eq." + assetId,
    is_published: "eq.true",
    limit: "1"
  });
  const response = await fetch(base + "/rest/v1/media_assets?" + query.toString(), {
    headers: {
      "apikey": env.SUPABASE_SERVICE_ROLE_KEY,
      "Authorization": "Bearer " + env.SUPABASE_SERVICE_ROLE_KEY
    }
  });
  if (!response.ok) throw new Error("Asset lookup failed");
  const rows = await response.json();
  if (!rows.length) return null;

  const itemQuery = new URLSearchParams({
    select: "id",
    id: "eq." + rows[0].catalog_item_id,
    is_published: "eq.true",
    limit: "1"
  });
  const itemResponse = await fetch(base + "/rest/v1/catalog_items?" + itemQuery.toString(), {
    headers: {
      "apikey": env.SUPABASE_SERVICE_ROLE_KEY,
      "Authorization": "Bearer " + env.SUPABASE_SERVICE_ROLE_KEY
    }
  });
  if (!itemResponse.ok) throw new Error("Catalog lookup failed");
  const items = await itemResponse.json();
  return items.length ? rows[0] : null;
}

function parseRange(value, size) {
  if (!value) return null;
  const match = /^bytes=(\d*)-(\d*)$/.exec(value.trim());
  if (!match || (!match[1] && !match[2])) return { invalid: true };
  let start, end;
  if (!match[1]) {
    const suffix = Number(match[2]);
    if (!Number.isSafeInteger(suffix) || suffix <= 0) return { invalid: true };
    start = Math.max(0, size - suffix);
    end = size - 1;
  } else {
    start = Number(match[1]);
    end = match[2] ? Number(match[2]) : size - 1;
  }
  if (!Number.isSafeInteger(start) || !Number.isSafeInteger(end) || start < 0 || end < start || start >= size) return { invalid: true };
  return { start, end: Math.min(end, size - 1) };
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const origin = request.headers.get("Origin") || "";
    const cors = corsHeaders(origin, env.ALLOWED_ORIGIN || "null");

    if (request.method === "OPTIONS") return new Response(null, { status: 204, headers: cors });
    if (request.method !== "GET" && request.method !== "HEAD") return new Response("Method not allowed", { status: 405, headers: cors });
    if (!url.pathname.startsWith("/media/")) return new Response("Not found", { status: 404, headers: cors });
    if (cors["Access-Control-Allow-Origin"] === "null") return new Response("Origin not allowed", { status: 403 });

    try {
      const user = await getAuthorizedUser(request, env);
      if (!user || !user.id) return new Response("Authentication required", { status: 401, headers: cors });

      const assetId = url.pathname.slice("/media/".length);
      if (!/^[0-9a-f-]{36}$/i.test(assetId)) return new Response("Not found", { status: 404, headers: cors });
      const asset = await getAsset(assetId, env);
      if (!asset) return new Response("Not found", { status: 404, headers: cors });

      const head = await env.VIDEO_BUCKET.head(asset.storage_key);
      if (!head) return new Response("Media object not found", { status: 404, headers: cors });
      const range = parseRange(request.headers.get("Range"), head.size);
      if (range && range.invalid) {
        return new Response(null, { status: 416, headers: { ...cors, "Content-Range": "bytes */" + head.size, "Accept-Ranges": "bytes" } });
      }

      const object = range
        ? await env.VIDEO_BUCKET.get(asset.storage_key, { range: { offset: range.start, length: range.end - range.start + 1 } })
        : await env.VIDEO_BUCKET.get(asset.storage_key);
      if (!object) return new Response("Media object not found", { status: 404, headers: cors });

      const headers = new Headers(cors);
      headers.set("Content-Type", asset.content_type || head.httpMetadata?.contentType || "application/octet-stream");
      headers.set("Accept-Ranges", "bytes");
      headers.set("Cache-Control", "private, no-store");
      headers.set("X-Content-Type-Options", "nosniff");
      headers.set("Content-Length", String(range ? range.end - range.start + 1 : head.size));
      if (range) {
        headers.set("Content-Range", "bytes " + range.start + "-" + range.end + "/" + head.size);
      }
      if (request.method === "HEAD") return new Response(null, { status: range ? 206 : 200, headers });
      return new Response(object.body, { status: range ? 206 : 200, headers });
    } catch (error) {
      return new Response("Media request failed", { status: 502, headers: cors });
    }
  }
};
