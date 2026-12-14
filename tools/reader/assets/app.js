'use strict';
const $ = id => document.getElementById(id);
const all = (s, root = document) => Array.from(root.querySelectorAll(s));
const narrow = matchMedia('(max-width:1159px)');
const mobile = matchMedia('(max-width:650px)');

const paths = {
  logo:     'M2 7l10-5 10 5-10 5zM2 12l10 5 10-5M2 17l10 5 10-5',
  left:     'M3 5q0-2 2-2h14q2 0 2 2v14q0 2-2 2H5q-2 0-2-2zM9 3v18',
  right:    'M3 5q0-2 2-2h14q2 0 2 2v14q0 2-2 2H5q-2 0-2-2zM15 3v18',
  map:      'M3 5l6-2 6 2 6-2v16l-6 2-6-2-6 2zM9 3v16M15 5v16',
  home:     'M3 10.5L12 3l9 7.5V20a1 1 0 0 1-1 1h-5.5v-6h-5v6H4a1 1 0 0 1-1-1z',
  eye:      'M2 12s3.6-7 10-7 10 7 10 7-3.6 7-10 7-10-7-10-7zM12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6z',
  moon:     'M21 12.8A9 9 0 1 1 11.2 3a7 7 0 0 0 9.8 9.8z',
  sun:      'M12 4V2m0 20v-2m8-8h2M2 12h2m13.66-5.66 1.41-1.41M4.93 19.07l1.41-1.41m0-11.32L4.93 4.93m14.14 14.14-1.41-1.41M16 12a4 4 0 1 1-8 0 4 4 0 0 1 8 0z',
  expand:   'M15 3h6v6M9 21H3v-6M21 3l-7 7M3 21l7-7',
  collapse: 'M4 14h6v6M20 10h-6V4M14 10l7-7M3 21l7-7',
  close:    'M5 5l14 14M5 19 19 5',
  chev:     'M9 6l6 6-6 6',
  chevLeft: 'M15 6l-6 6 6 6',
  prev:     'M6 5v14M19 5 9 12l10 7z',
  next:     'M18 5v14M5 5l10 7-10 7z',
  play:     'M7 4l12 8-12 8z',
  pause:    'M8 5v14M16 5v14',
  reset:    'M3 11a9 9 0 1 1 2 7M3 4v7h7',
  arrow:    'M12 2v19m-5-5 5 5 5-5',
  diagram:  'M3 5h18v14H3zM7 15l3-4 3 3 4-5',
  widget:   'M4 6h16M4 12h10M4 18h7m9-4 4 3-4 3z',
};

function icon(name) {
  return '<svg class="ico" aria-hidden="true" viewBox="0 0 24 24"><path d="' + (paths[name] || '') + '"/></svg>';
}

// Shared stepper helper for Edge-AI interactive widgets
const pauseHooks = [];
function registerPause(fn) { pauseHooks.push(fn); }
function pauseAllWidgets() { pauseHooks.forEach(fn => fn()); }
document.addEventListener('visibilitychange', () => { if (document.hidden) pauseAllWidgets(); });
window.addEventListener('pagehide', pauseAllWidgets);

function bindStepper({ root, count, start = 1, intervalMs = 1400, onStep }) {
  if (!root) return { move() {}, show() {}, pause() {}, getPos: () => start };
  all('[data-icon]', root).forEach(el => {
    if (!el.querySelector('svg')) el.insertAdjacentHTML('afterbegin', icon(el.dataset.icon));
  });
  let pos = start;
  let timer = null;
  const slider = root.querySelector('[data-step-range]');
  const label = root.querySelector('[data-step-no]');
  const btnPrev = root.querySelector('[data-prev]');
  const btnNext = root.querySelector('[data-next]');
  const btnPlay = root.querySelector('[data-play]');
  const btnReset = root.querySelector('[data-reset]');
  if (slider) { slider.min = 1; slider.max = count; }

  function pause() {
    clearInterval(timer);
    timer = null;
    if (btnPlay) {
      btnPlay.innerHTML = icon('play');
      btnPlay.setAttribute('aria-label', pos === count ? '重新播放' : '自动播放');
    }
  }
  registerPause(pause);

  function show(v, animate = true) {
    pos = Math.min(count, Math.max(1, v));
    if (slider) slider.value = pos;
    if (label) label.textContent = pos + ' / ' + count;
    if (btnPrev) btnPrev.disabled = pos === 1;
    if (btnNext) btnNext.disabled = pos === count;
    if (pos === count || !timer) pause();
    onStep(pos, animate);
  }
  function move(v) { pause(); show(v, true); }
  if (btnNext) btnNext.onclick = () => move(pos + 1);
  if (btnPrev) btnPrev.onclick = () => move(pos - 1);
  if (btnReset) btnReset.onclick = () => move(1);
  if (slider) slider.oninput = () => move(+slider.value);
  if (btnPlay) btnPlay.onclick = () => {
    if (timer) { pause(); return; }
    if (pos === count) show(1, true);
    btnPlay.innerHTML = icon('pause');
    btnPlay.setAttribute('aria-label', '暂停播放');
    timer = setInterval(() => show(pos + 1, true), intervalMs);
  };
  show(start, false);
  return { move, show, pause, getPos: () => pos };
}

(function initShell() {
  // Hydrate all [data-icon] buttons/links
  all('[data-icon]').forEach(b => {
    if (!b.querySelector('svg')) b.insertAdjacentHTML('afterbegin', icon(b.dataset.icon));
  });

  // 1. Theme toggle + continuous Eye-Care Warmth slider (0% crisp white -> 100% warm parchment)
  const WARM_STOPS = {
    '--canvas':      [[242,244,247], [233,224,206]],
    '--paper':       [[255,255,255], [246,239,223]],
    '--muted':       [[245,247,250], [237,227,206]],
    '--code-bg':     [[246,248,250], [239,230,211]],
    '--code-bar':    [[237,241,245], [228,216,192]],
    '--rule':        [[226,231,237], [215,202,178]],
    '--rule-strong': [[203,212,222], [196,180,152]],
    '--ink':         [[21,34,45],    [38,32,23]],
    '--body':        [[44,58,71],    [60,52,41]],
    '--soft':        [[90,106,120],  [106,95,80]],
    '--quiet':       [[123,138,151], [138,126,108]],
    '--diag-bg':     [[255,255,255], [247,241,227]],
  };

  let warmth = (() => {
    try {
      const v = localStorage.getItem('edge-ai-warmth');
      if (v !== null && v !== '') {
        const n = Number(v);
        if (!Number.isNaN(n)) return Math.max(0, Math.min(100, Math.round(n)));
      }
    } catch {}
    return 35;
  })();

  function clearWarmVars() {
    const st = document.documentElement.style;
    for (const k of Object.keys(WARM_STOPS)) st.removeProperty(k);
    st.removeProperty('--diag-sepia');
  }

  function applyWarmth(val, save = true) {
    warmth = Math.max(0, Math.min(100, Math.round(val)));
    const dark = document.documentElement.getAttribute('data-theme') === 'dark';
    const st = document.documentElement.style;
    if (dark) {
      clearWarmVars();
    } else {
      const t = warmth / 100;
      for (const [k, [a, b]] of Object.entries(WARM_STOPS)) {
        const r = Math.round(a[0] + (b[0] - a[0]) * t);
        const g = Math.round(a[1] + (b[1] - a[1]) * t);
        const bl = Math.round(a[2] + (b[2] - a[2]) * t);
        st.setProperty(k, `rgb(${r},${g},${bl})`);
      }
      st.setProperty('--diag-sepia', (0.085 * t).toFixed(3));
    }
    const range = $('eyeRange');
    const out = $('eyeVal');
    if (range) range.value = String(warmth);
    if (out) {
      if (dark) {
        out.textContent = warmth + '% · 浅色生效';
      } else {
        const tag = warmth === 0 ? '清爽纯白' : warmth <= 40 ? '轻度柔和' : warmth <= 75 ? '暖纸护眼' : '深度羊皮纸';
        out.textContent = warmth + '% · ' + tag;
      }
    }
    all('.eye-preset').forEach(btn => {
      btn.setAttribute('aria-pressed', String(Number(btn.dataset.warm) === warmth));
    });
    if (save) {
      try { localStorage.setItem('edge-ai-warmth', String(warmth)); } catch {}
    }
  }

  const themeBtn = $('themeBtn');
  function applyTheme(dark) {
    document.documentElement.setAttribute('data-theme', dark ? 'dark' : 'light');
    if (themeBtn) {
      themeBtn.innerHTML = icon(dark ? 'sun' : 'moon');
      themeBtn.setAttribute('aria-label', dark ? '切换为浅色护眼主题' : '切换为深色主题');
    }
    applyWarmth(warmth, false);
  }
  const savedTheme = (() => { try { return localStorage.getItem('edge-ai-theme'); } catch { return null; } })();
  applyTheme(savedTheme === 'dark');
  if (themeBtn) {
    themeBtn.onclick = () => {
      const next = document.documentElement.getAttribute('data-theme') !== 'dark';
      applyTheme(next);
      try { localStorage.setItem('edge-ai-theme', next ? 'dark' : 'light'); } catch {}
    };
  }

  // Eye-care popover toggle & slider events
  const eyeBtn = $('eyeBtn');
  const eyePop = $('eyePop');
  function closeEye() {
    if (eyePop) eyePop.hidden = true;
    if (eyeBtn) eyeBtn.setAttribute('aria-expanded', 'false');
  }
  if (eyeBtn && eyePop) {
    eyeBtn.onclick = () => {
      closeType();
      const open = eyePop.hidden;
      eyePop.hidden = !open;
      eyeBtn.setAttribute('aria-expanded', String(open));
    };
    const setWarmFromUi = v => {
      // Keep current theme untouched: in dark mode only persist warmth preference for light mode
      applyWarmth(v, true);
    };
    const eyeRange = $('eyeRange');
    if (eyeRange) eyeRange.oninput = () => setWarmFromUi(Number(eyeRange.value));
    all('.eye-preset').forEach(btn => {
      btn.onclick = () => setWarmFromUi(Number(btn.dataset.warm));
    });
    for (const ev of ['pointerdown', 'focusin']) {
      document.addEventListener(ev, e => {
        if (!e.target.closest('#eyePop,#eyeBtn')) closeEye();
      });
    }
  }

  // 2. Real Browser Fullscreen (keeps topbar & both drawers intact!)
  const fsBtn = $('fsBtn');
  function syncFs() {
    if (!fsBtn) return;
    const isFs = !!document.fullscreenElement;
    fsBtn.innerHTML = icon(isFs ? 'collapse' : 'expand');
    fsBtn.classList.toggle('is-on', isFs);
    fsBtn.setAttribute('aria-label', isFs ? '退出全屏 (Esc)' : '全屏阅读（保留抽屉）');
  }
  syncFs();
  if (fsBtn) {
    fsBtn.onclick = async () => {
      try {
        if (!document.fullscreenElement) {
          await document.documentElement.requestFullscreen();
        } else {
          await document.exitFullscreen();
        }
      } catch (e) {
        // Fallback notice if browser blocks fullscreen
        syncFs();
      }
    };
    document.addEventListener('fullscreenchange', syncFs);
  }

  // 3. Hover tooltips (#tip)
  const tipEl = $('tip');
  let tipTimer;
  function hideTip() { clearTimeout(tipTimer); if (tipEl) tipEl.hidden = true; }
  function showTip(e) {
    if (!tipEl) return;
    const btn = e.target.closest('.tool,.zoom-fab,.lb-btn');
    if (!btn || btn.disabled) return;
    if (e.type === 'focusin' && !btn.matches(':focus-visible')) return;
    const txt = btn.getAttribute('aria-label');
    if (!txt) return;
    hideTip();
    tipTimer = setTimeout(() => {
      if (!btn.getClientRects().length) return;
      const b = btn.getBoundingClientRect();
      tipEl.textContent = txt;
      tipEl.hidden = false;
      tipEl.style.left = Math.max(8, Math.min(innerWidth - tipEl.offsetWidth - 8, b.left + (b.width - tipEl.offsetWidth) / 2)) + 'px';
      tipEl.style.top = (b.bottom + 40 < innerHeight ? b.bottom + 6 : b.top - 34) + 'px';
    }, 300);
  }
  document.addEventListener('pointerover', e => { if (e.pointerType === 'mouse') showTip(e); });
  document.addEventListener('focusin', showTip);
  for (const ev of ['pointerout', 'focusout', 'pointerdown', 'keydown', 'wheel']) {
    document.addEventListener(ev, hideTip);
  }

  // 4. Smooth accordions ([data-acc]: left categories, QA cards, map details)
  all('[data-acc]').forEach(acc => {
    const trigger = acc.querySelector(':scope > button');
    if (!trigger) return;
    trigger.onclick = () => {
      const open = acc.classList.toggle('open');
      trigger.setAttribute('aria-expanded', String(open));
    };
  });

  // 5. Left & Right drawers with persistence + reflow anchor preservation
  const body = document.body;
  const scroller = $('scroller');
  const drawers = { left: $('library'), right: $('outline') };
  const hasLeft = !!drawers.left;
  const hasRight = !!drawers.right;
  let modal = null;

  const docked = (() => {
    try {
      const raw = JSON.parse(localStorage.getItem('edge-ai-drawers') || 'null');
      return {
        left: raw && typeof raw.left === 'boolean' ? raw.left : true,
        right: raw && typeof raw.right === 'boolean' ? raw.right : true,
      };
    } catch {
      return { left: true, right: true };
    }
  })();

  function saveDrawers() {
    try { localStorage.setItem('edge-ai-drawers', JSON.stringify(docked)); } catch {}
  }

  function reflow(change) {
    const art = scroller && scroller.querySelector('article');
    if (!scroller || !art) { change(); return; }
    const y = scroller.getBoundingClientRect().top;
    const nodes = Array.from(art.children);
    const anchor = nodes.find(n => n.getBoundingClientRect().bottom > y + 6);
    const offset = anchor && anchor.getBoundingClientRect().top - y;
    const wasTop = scroller.scrollTop < 2;
    change();
    if (anchor && !wasTop) {
      scroller.scrollTop += anchor.getBoundingClientRect().top - scroller.getBoundingClientRect().top - offset;
    }
  }

  function setDrawers() {
    for (const [side, exists] of [['left', hasLeft], ['right', hasRight]]) {
      const on = exists && (narrow.matches ? modal === side : docked[side]);
      body.classList.toggle(side, on);
      const btn = $(side + 'Btn');
      if (btn) btn.setAttribute('aria-expanded', String(on));
    }
    const topEl = $('top');
    const mainEl = document.querySelector('main');
    if (topEl) topEl.inert = !!modal;
    if (mainEl) mainEl.inert = !!modal;
  }

  function closeModal() {
    if (!modal) return;
    const side = modal;
    modal = null;
    setDrawers();
    const btn = $(side + 'Btn');
    if (btn) btn.focus({ preventScroll: true });
  }

  function closeType() {
    const t = $('type');
    const tb = $('typeBtn');
    if (t) t.hidden = true;
    if (tb) tb.setAttribute('aria-expanded', 'false');
  }

  for (const side of ['left', 'right']) {
    const btn = $(side + 'Btn');
    if (!btn) continue;
    btn.onclick = () => {
      closeType();
      closeEye();
      if (narrow.matches) {
        modal = modal === side ? null : side;
        setDrawers();
        if (modal && drawers[side]) drawers[side].focus({ preventScroll: true });
      } else {
        reflow(() => { docked[side] = !docked[side]; saveDrawers(); setDrawers(); });
      }
    };
  }
  all('[data-close],#shade').forEach(x => { x.onclick = closeModal; });
  narrow.addEventListener('change', () => { closeModal(); setDrawers(); });
  setDrawers();
  requestAnimationFrame(() => document.documentElement.classList.remove('no-anim'));

  // 6. Aa Font-size popover (scales ALL article elements proportionally + preserves reading position)
  const typeBtn = $('typeBtn');
  const typePop = $('type');
  if (typeBtn && typePop) {
    let size = (() => {
      try {
        const v = Number(localStorage.getItem('edge-ai-fontsize'));
        if (v >= 14 && v <= 22) return v;
      } catch {}
      return mobile.matches ? 16 : 17;
    })();

    function applySize(delta, save = true) {
      size = Math.max(14, Math.min(22, size + delta));
      reflow(() => { document.documentElement.style.setProperty('--size', size + 'px'); });
      const out = $('font');
      if (out) out.textContent = size + ' px';
      if ($('minus')) $('minus').disabled = size === 14;
      if ($('plus')) $('plus').disabled = size === 22;
      if (save) {
        try { localStorage.setItem('edge-ai-fontsize', String(size)); } catch {}
      }
    }

    typeBtn.onclick = () => {
      closeEye();
      const open = typePop.hidden;
      typePop.hidden = !open;
      typeBtn.setAttribute('aria-expanded', String(open));
    };
    for (const ev of ['pointerdown', 'focusin']) {
      document.addEventListener(ev, e => {
        if (!e.target.closest('#type,#typeBtn')) closeType();
      });
    }
    if ($('minus')) $('minus').onclick = () => applySize(-1);
    if ($('plus')) $('plus').onclick = () => applySize(1);
    applySize(0, false);
  }

  // 7. Code copy buttons
  all('.code-copy').forEach(btn => {
    btn.onclick = async () => {
      const code = btn.closest('.code-wrap')?.querySelector('code')?.textContent || '';
      try {
        await navigator.clipboard.writeText(code);
        btn.textContent = '已复制';
        setTimeout(() => { btn.textContent = '复制'; }, 1400);
      } catch {
        btn.textContent = '请手动复制';
        setTimeout(() => { btn.textContent = '复制'; }, 1400);
      }
    };
  });

  // 8. Right Outline gliding pill + auto-scroll + progress bar (Reader pages)
  const toc = $('toc');
  const tocPill = $('tocPill');
  const outlineDrawer = $('outline');
  if (toc && scroller && outlineDrawer) {
    const pairs = all('a.jump', toc)
      .map(a => [document.getElementById(a.getAttribute('href').slice(1)), a])
      .filter(([node]) => !!node);
    let lastActive = null;

    function positionPill(link) {
      if (!link || !tocPill) return;
      tocPill.style.opacity = '1';
      tocPill.style.height = link.offsetHeight + 'px';
      tocPill.style.transform = 'translateY(' + link.offsetTop + 'px)';
    }
    function ensureOutlineVisible(link) {
      if (!link || !body.classList.contains('right')) return;
      const box = outlineDrawer.getBoundingClientRect();
      const rect = link.getBoundingClientRect();
      const pad = 54;
      if (rect.top < box.top + pad) {
        outlineDrawer.scrollTo({ top: Math.max(0, outlineDrawer.scrollTop + (rect.top - box.top) - pad), behavior: 'smooth' });
      } else if (rect.bottom > box.bottom - pad) {
        outlineDrawer.scrollTo({ top: outlineDrawer.scrollTop + (rect.bottom - box.bottom) + pad, behavior: 'smooth' });
      }
    }
    function syncScroll() {
      const max = scroller.scrollHeight - scroller.clientHeight;
      const pct = max > 0 ? Math.min(100, Math.max(0, (scroller.scrollTop / max) * 100)) : 0;
      if ($('progress')) $('progress').style.width = pct.toFixed(1) + '%';
      if (!pairs.length) return;
      const top = scroller.getBoundingClientRect().top;
      const atBottom = max - scroller.scrollTop < 4;
      const active = atBottom
        ? pairs[pairs.length - 1]
        : pairs.findLast(([n]) => n.getBoundingClientRect().top <= top + 96) || pairs[0];
      for (const item of pairs) {
        if (item === active) item[1].setAttribute('aria-current', 'location');
        else item[1].removeAttribute('aria-current');
      }
      if (active) {
        positionPill(active[1]);
        if (active[1] !== lastActive) {
          lastActive = active[1];
          ensureOutlineVisible(active[1]);
        }
      }
    }
    function jump(id) {
      const node = document.getElementById(id);
      if (!node) return;
      closeModal();
      scroller.scrollTop = id === 'intro'
        ? 0
        : scroller.scrollTop + node.getBoundingClientRect().top - scroller.getBoundingClientRect().top - 16;
      syncScroll();
      requestAnimationFrame(syncScroll);
    }
    toc.addEventListener('click', e => {
      const a = e.target.closest('a[href^="#"]');
      if (a) { e.preventDefault(); jump(a.hash.slice(1)); }
    });
    scroller.addEventListener('scroll', syncScroll, { passive: true });
    addEventListener('resize', () => positionPill(lastActive));
    window.addEventListener('load', () => { if (location.hash) jump(location.hash.slice(1)); else syncScroll(); });
    requestAnimationFrame(syncScroll);
  }

  // 9. Diagram Gallery Lightbox (strictly .diagram-stage > img)
  const lb = $('lightbox');
  const diagrams = all('.diagram-fig')
    .map(fig => ({
      title: fig.dataset.title || '矢量图解',
      media: fig.querySelector('.diagram-stage > img'),
      caption: fig.querySelector('figcaption')?.textContent || '',
    }))
    .filter(d => d.media);

  if (lb && diagrams.length) {
    let lbIdx = 0;
    let lbReturn = null;
    function renderLb(idx) {
      lbIdx = (idx + diagrams.length) % diagrams.length;
      const item = diagrams[lbIdx];
      $('lbTitle').textContent = item.title;
      $('lbCap').textContent = item.caption;
      $('lbCount').textContent = (lbIdx + 1) + ' / ' + diagrams.length;
      const img = document.createElement('img');
      img.src = item.media.src;
      img.alt = item.media.alt;
      $('lbCanvas').replaceChildren(img);
      $('lbPrev').disabled = diagrams.length <= 1;
      $('lbNext').disabled = diagrams.length <= 1;
    }
    function openLb(idx, trigger) {
      lbReturn = trigger || null;
      renderLb(idx);
      lb.classList.add('open');
      lb.setAttribute('aria-hidden', 'false');
      $('lbClose').focus({ preventScroll: true });
    }
    function closeLb() {
      lb.classList.remove('open');
      lb.setAttribute('aria-hidden', 'true');
      if (lbReturn) lbReturn.focus({ preventScroll: true });
    }
    all('.diagram-stage').forEach((stage, idx) => {
      stage.onclick = () => openLb(idx, stage);
      stage.onkeydown = e => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); openLb(idx, stage); } };
    });
    $('lbPrev').onclick = () => renderLb(lbIdx - 1);
    $('lbNext').onclick = () => renderLb(lbIdx + 1);
    $('lbClose').onclick = closeLb;
    lb.addEventListener('click', e => { if (e.target === lb) closeLb(); });
    document.addEventListener('keydown', e => {
      if (!lb.classList.contains('open')) return;
      if (e.key === 'Escape') { e.stopPropagation(); closeLb(); }
      if (e.key === 'ArrowLeft' && diagrams.length > 1) renderLb(lbIdx - 1);
      if (e.key === 'ArrowRight' && diagrams.length > 1) renderLb(lbIdx + 1);
    });
  }
})();
