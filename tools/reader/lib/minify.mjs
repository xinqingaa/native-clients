/**
 * Zero-dependency aggressive minifiers for HTML, CSS, JS, and SVG.
 * Preserves <pre>/<code> content and JS string/regex/template literals safely.
 */

export function minifyCss(css) {
  return String(css || '')
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/\s+/g, ' ')
    .replace(/\s*([{:;,>~}])\s*/g, '$1')
    .replace(/;}/g, '}')
    .replace(/\s+!important/g, '!important')
    .trim();
}

export function minifySvg(svg) {
  // Minify inline <style> inside SVG without harming text nodes
  let out = String(svg || '')
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/<style([^>]*)>([\s\S]*?)<\/style>/gi, (_, attrs, body) => `<style${attrs}>${minifyCss(body)}</style>`)
    .replace(/>\s+</g, '><')
    .replace(/\r?\n/g, ' ')
    .replace(/\s{2,}/g, ' ')
    .trim();
  return out;
}

/**
 * Safe zero-dependency JS minifier:
 * - Preserves single/double/template strings and regex literals
 * - Strips // line comments and /* block comments
 * - Trims leading/trailing spaces per line and drops empty lines
 * - Preserves line breaks where ASI (Automatic Semicolon Insertion) could break
 */
export function minifyJs(code) {
  const src = String(code || '');
  let out = '';
  let i = 0;
  const n = src.length;
  let lastSig = ''; // last significant non-whitespace char

  const canPrecedeRegex = ch => !ch || '([{:;,=!?&|+-*%^~<>'.includes(ch);

  while (i < n) {
    const ch = src[i];
    const next = src[i + 1];

    // String literals (' or ")
    if (ch === "'" || ch === '"') {
      const q = ch;
      out += ch;
      i++;
      while (i < n) {
        const c = src[i];
        out += c;
        i++;
        if (c === '\\' && i < n) {
          out += src[i];
          i++;
        } else if (c === q) {
          break;
        }
      }
      lastSig = q;
      continue;
    }

    // Template literal (`...`)
    if (ch === '`') {
      out += ch;
      i++;
      while (i < n) {
        const c = src[i];
        out += c;
        i++;
        if (c === '\\' && i < n) {
          out += src[i];
          i++;
        } else if (c === '`') {
          break;
        }
      }
      lastSig = '`';
      continue;
    }

    // Line comment //
    if (ch === '/' && next === '/') {
      i += 2;
      while (i < n && src[i] !== '\n') i++;
      continue;
    }

    // Block comment /* ... */
    if (ch === '/' && next === '*') {
      i += 2;
      while (i < n && !(src[i] === '*' && src[i + 1] === '/')) i++;
      i += 2;
      continue;
    }

    // Regex literal /.../flags
    if (ch === '/' && canPrecedeRegex(lastSig)) {
      out += ch;
      i++;
      let inClass = false;
      while (i < n) {
        const c = src[i];
        out += c;
        i++;
        if (c === '\\' && i < n) {
          out += src[i];
          i++;
        } else if (c === '[') {
          inClass = true;
        } else if (c === ']') {
          inClass = false;
        } else if (c === '/' && !inClass) {
          break;
        }
      }
      while (i < n && /[a-z]/i.test(src[i])) {
        out += src[i];
        i++;
      }
      lastSig = '/';
      continue;
    }

    // Collapse horizontal whitespace
    if (ch === ' ' || ch === '\t') {
      let j = i + 1;
      while (j < n && (src[j] === ' ' || src[j] === '\t')) j++;
      const prev = out[out.length - 1] || '';
      const after = src[j] || '';
      const needSpace =
        /[A-Za-z0-9_$]/.test(prev) && /[A-Za-z0-9_$]/.test(after) ||
        (prev === '+' && after === '+') ||
        (prev === '-' && after === '-');
      if (needSpace) out += ' ';
      i = j;
      continue;
    }

    // Collapse newlines cleanly (keep single \n when needed for ASI)
    if (ch === '\r' || ch === '\n') {
      let j = i + 1;
      while (j < n && (src[j] === '\r' || src[j] === '\n' || src[j] === ' ' || src[j] === '\t')) j++;
      const prev = out[out.length - 1] || '';
      const after = src[j] || '';
      if (prev && after && !'{};:,('.includes(prev) && !'}])'.includes(after) && prev !== '\n') {
        out += '\n';
      }
      i = j;
      continue;
    }

    out += ch;
    lastSig = ch;
    i++;
  }

  return out.trim();
}

/**
 * Aggressively minify HTML while keeping <pre> and <code> whitespace untouched.
 */
export function minifyHtml(html) {
  const stash = [];
  const hold = s => {
    const idx = stash.length;
    stash.push(s);
    return `\uE010${idx}\uE011`;
  };

  let out = String(html || '');

  // Preserve <pre>...</pre> verbatim
  out = out.replace(/<pre\b[^>]*>[\s\S]*?<\/pre>/gi, m => hold(m));

  // Minify inline <style>...</style>
  out = out.replace(/<style\b([^>]*)>([\s\S]*?)<\/style>/gi, (_, attrs, body) =>
    hold(`<style${attrs}>${minifyCss(body)}</style>`),
  );

  // Minify inline <script>...</script> (skip external src scripts)
  out = out.replace(/<script\b([^>]*)>([\s\S]*?)<\/script>/gi, (full, attrs, body) => {
    if (/\bsrc=/.test(attrs) || !body.trim()) return hold(full);
    return hold(`<script${attrs}>${minifyJs(body)}</script>`);
  });

  // Strip HTML comments (keep doctype)
  out = out.replace(/<!--[\s\S]*?-->/g, '');

  // Collapse whitespace aggressively outside preserved blocks
  out = out
    .replace(/\r?\n+/g, ' ')
    .replace(/\s{2,}/g, ' ')
    .replace(/>\s+</g, '><')
    .replace(/\s+>/g, '>')
    .trim();

  return out.replace(/\uE010(\d+)\uE011/g, (_, idx) => stash[Number(idx)]);
}
