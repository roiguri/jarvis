---
name: pr-review-sorter
description: Build a review-ordered, annotated GitHub PR link for the PR Review Sorter Chrome extension. Manual invocation only (/pr-review-sorter <PR number or URL>).
disable-model-invocation: true
argument-hint: <PR number or URL>
---

# PR Review Sorter

Decide the best order for a human to read a PR's changed files, optionally highlight key
lines with comments, and hand back one link. The PR Review Sorter Chrome extension
applies it. The target PR is `$ARGUMENTS`.

## Steps

1. **Get the file list.** `gh pr view <n> --json files -q '.files[].path'` (or read the diff).
2. **Order for a human reviewer**, not alphabetically: entry points / API surface → core
   logic → callers → config/schema → generated or vendored files → tests last. Group related files.
3. **Write one short reason per file.** Optional, but it makes the link far more useful.
4. **Optionally add notes** (highlighted lines with a comment) on the lines that matter.
5. **Build the link** and give it to the user.

## Privacy rules (important)

- Keep the plan **inside the link** (URL hash). Never publish it to a gist, paste site, or any
  remote host: plans contain file paths and comments about the code, which may be private.
- Do not use `pr_order_gist` or `pr_order_url`.
- Use full repo-relative paths in `p` (the extension matches loosely, so bare filenames can hit the wrong file).

## Build the link

Put the token in the **hash** on the PR's files URL:

```
https://github.com/<owner>/<repo>/pull/<n>/files#pr_order_z=<token>
```

`<token>` is base64url of raw-DEFLATE of this JSON (compressed; use plain `#pr_order=` base64url without deflate for tiny plans):

```json
{ "v": 1, "files": [
  { "p": "src/index.ts", "r": "entry point",
    "notes": [ { "l": 42, "t": "session middleware must run before routes" } ] },
  { "p": "src/api/routes.ts", "r": "the API surface",
    "notes": [ { "f": 10, "to": 18, "s": "R", "t": "new login handler: is `user` in scope?" } ] }
] }
```

Fields: `p` path (required), `r` reason, `notes[]`: `l` single line, or `f`+`to` range,
`s` side `"R"` new (default) / `"L"` old, `t` comment. Line numbers are the diff gutter numbers.

```bash
node -e 'const z=require("zlib");const f=[{p:"src/index.ts",r:"entry",notes:[{l:42,t:"runs before routes"}]}];
const t=z.deflateRawSync(Buffer.from(JSON.stringify({v:1,files:f}))).toString("base64url");
console.log("https://github.com/OWNER/REPO/pull/N/files#pr_order_z="+t)'
```

## Notes

- Files left out of the plan still show, after the ordered ones.
- The extension caches the plan per PR; the reviewer can click **Erase** in the order panel to restore GitHub's order.
- The reviewer needs the extension installed (source: `C:\dev\pr-review-sorter-extension`).
- Comments appear labeled "Review agent" and are only as trustworthy as whoever made the link.
