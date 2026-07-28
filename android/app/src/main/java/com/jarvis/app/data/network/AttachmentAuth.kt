package com.jarvis.app.data.network

import okhttp3.Request

/**
 * Attaches the device token to an attachment fetch — the same `Authorization: Bearer <token>`
 * shape every other authenticated call in this app already carries, never a second token
 * mechanism. A plain function over [okhttp3.Interceptor.Chain] so the header logic is unit
 * tested without standing up OkHttp's chain interface; [AttachmentImageLoaderFactory] is the
 * thin interceptor that calls it.
 *
 * [expectedHost] is the signed-in `base_url`'s own host: the token is attached only when the
 * request's host matches it, never unconditionally. This loader is scoped to hub attachments
 * today, so the check changes nothing observable yet — but a bearer token is exactly the kind
 * of thing that must never ride along to a host nobody asked it to, in case this loader is
 * ever pointed at something else.
 *
 * A null [token], a null [expectedHost] (no active session), or a host mismatch all leave the
 * request untouched — the fetch then fails naturally (401, or simply reaches the wrong host
 * with nothing to leak) rather than this layer inventing a different failure mode.
 */
internal fun withAttachmentAuth(request: Request, token: String?, expectedHost: String?): Request {
    if (token == null || expectedHost == null || request.url.host != expectedHost) return request
    return request.newBuilder().header("Authorization", "Bearer $token").build()
}
