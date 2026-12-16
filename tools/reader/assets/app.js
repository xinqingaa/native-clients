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
  tune:     'M4 7h16M4 17h16M9 4v6M15 14v6',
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

// Store public article IDs and the paragraph at the viewport edge, never widget inputs.
const recentKey = 'native-reading-v1';
function historyItems() {
  try {
    const rows = JSON.parse(localStorage.getItem(recentKey));
    if (Array.isArray(rows)) return rows.filter(row => row && typeof row.path === 'string');
  } catch {}
  return [];
}

function bindDesk() {
  const recents = $('recents');
  const catalogEl = $('catalog');
  if (!recents || !catalogEl) return;
  const catalog = all('a', catalogEl.content);
  function refresh() {
    const rows = historyItems()
      .map(entry => ({ entry, link: catalog.find(a => a.getAttribute('href') === entry.path) }))
      .filter(row => row.link);
    recents.hidden = !rows.length;
    $('recentRows').replaceChildren();
    rows.forEach(({ entry, link }, idx) => {
      const a = document.createElement('a');
      a.href = link.getAttribute('href');
      const main = document.createElement('span');
      main.className = 'rec-main';
      if (idx === 0) {
        const tag = document.createElement('span');
        tag.className = 'rec-tag';
        tag.textContent = '上次阅读';
        main.append(tag);
      }
      const title = document.createElement('span');
      title.className = 'rec-title';
      title.textContent = link.textContent;
      main.append(title);
      if (entry.section) {
        const sec = document.createElement('span');
        sec.className = 'rec-sec';
        sec.textContent = '· ' + entry.section;
        main.append(sec);
      }
      const label = document.createElement('small');
      label.textContent = link.dataset.book;
      a.append(main, label);
      $('recentRows').append(a);
    });
  }
  $('clearRecent').onclick = () => {
    try { localStorage.removeItem(recentKey); } catch {}
    refresh();
  };
  window.addEventListener('pageshow', refresh);
  window.addEventListener('storage', refresh);
  refresh();
}

function readPosition(scroller) {
  const article = scroller?.querySelector('.doc-article');
  if (!article) return;
  const path = location.pathname.split('/').slice(-2).join('/');
  const blocks = Array.from(article.children);
  const saved = historyItems().find(row => row.path === path);
  const top = () => scroller.getBoundingClientRect().top;
  let timer;
  function persist() {
    clearTimeout(timer);
    timer = null;
    const block = blocks.find(el => el.getBoundingClientRect().bottom > top()) || blocks.at(-1);
    const index = blocks.indexOf(block);
    const anchor = blocks.slice(0,index+1).findLast(el => el.id) || blocks[0];
    const heading = blocks.slice(0,index+1).findLast(el => el.matches('h2,h3'));
    const row = {path, id:anchor.id, offset:index-blocks.indexOf(anchor),
      fraction: scroller.scrollTop ? (top()-block.getBoundingClientRect().top)/Math.max(1,block.offsetHeight) : null,
      section:heading?.textContent || ''};
    try {localStorage.setItem(recentKey,JSON.stringify([row,...historyItems().filter(r => r.path !== path)].slice(0,6)));} catch {}
  }
  if (!location.hash && saved?.fraction != null) {
    const start = blocks.findIndex(el => el.id === saved.id);
    const block = start >= 0 && (blocks[start+saved.offset] || blocks[start]);
    if (block) scroller.scrollTop += block.getBoundingClientRect().top-top()+block.offsetHeight*saved.fraction;
  }
  persist();
  scroller.addEventListener('scroll', () => { clearTimeout(timer); timer = setTimeout(persist,250); }, {passive:true});
  window.addEventListener('pagehide', () => { if (timer) persist(); });
}

function paintRange(el) {
  const span = Number(el.max || 100) - Number(el.min);
  el.style.setProperty('--fill', 100 * (el.value - el.min) / (span || 1) + '%');
}
document.addEventListener('input',e => { if(e.target.type === 'range') paintRange(e.target); });
window.addEventListener('load',() => all('input[type=range]').forEach(paintRange));
bindDesk();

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
  const speed = document.createElement('select');
  speed.setAttribute('aria-label','播放速度');
  for (const rate of [0.5,1,1.5,2]) speed.add(new Option(rate+'×',rate));
  speed.value = '1';
  if (slider) {
    slider.min = 1;
    slider.max = count;
    const track = document.createElement('div');
    track.className = 'step-track';
    slider.before(track);
    track.append(slider);
    for(let i=1; i<count-1; i++) {
      const dot = document.createElement('i');
      dot.style.left = 100*i/(count-1) + '%';
      track.append(dot);
    }
    track.parentElement.append(speed);
  }
  speed.onchange = () => { if(timer) {pause();btnPlay.click();} };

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
    if (slider) {
      slider.value = pos;
      paintRange(slider);
      all('.step-track i',root).forEach((dot,i) => { dot.hidden = i+2 === pos; });
    }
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
    timer = setInterval(() => show(pos + 1, true), intervalMs / Number(speed.value));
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
    '--selected':    [[220,239,234], [228,224,202]],
    '--select-ink':  [[13,88,79],    [48,72,46]],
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

  function applyTheme(dark) {
    document.documentElement.setAttribute('data-theme', dark ? 'dark' : 'light');
    all('[data-theme-pick]').forEach(btn => {
      btn.setAttribute('aria-pressed', String(btn.dataset.themePick === (dark ? 'dark' : 'light')));
    });
    applyWarmth(warmth, false);
  }
  const savedTheme = (() => { try { return localStorage.getItem('edge-ai-theme'); } catch { return null; } })();
  applyTheme(savedTheme === 'dark');
  all('[data-theme-pick]').forEach(btn => {
    btn.onclick = () => {
      const dark = btn.dataset.themePick === 'dark';
      applyTheme(dark);
      try { localStorage.setItem('edge-ai-theme', dark ? 'dark' : 'light'); } catch {}
    };
  });

  // Unified reading preferences popover (font size + theme + eye-care warmth)
  const prefsBtn = $('prefsBtn');
  const prefsPop = $('prefsPop');
  function closePrefs() {
    if (prefsPop) prefsPop.hidden = true;
    if (prefsBtn) prefsBtn.setAttribute('aria-expanded', 'false');
  }
  if (prefsBtn && prefsPop) {
    prefsBtn.onclick = () => {
      const open = prefsPop.hidden;
      prefsPop.hidden = !open;
      prefsBtn.setAttribute('aria-expanded', String(open));
      if (open && $('eyeRange')) paintRange($('eyeRange'));
    };
    const setWarmFromUi = v => {
      applyWarmth(v, true);
      if ($('eyeRange')) paintRange($('eyeRange'));
    };
    const eyeRange = $('eyeRange');
    if (eyeRange) eyeRange.oninput = () => setWarmFromUi(Number(eyeRange.value));
    all('.eye-preset').forEach(btn => {
      btn.onclick = () => setWarmFromUi(Number(btn.dataset.warm));
    });
    for (const ev of ['pointerdown', 'focusin']) {
      document.addEventListener(ev, e => {
        if (!e.target.closest('#prefsPop,#prefsBtn')) closePrefs();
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

  // 3. Hover tooltips (#tip): toolbar buttons + full titles for truncated drawer/lightbox items
  const tipEl = $('tip');
  let tipTimer;
  function hideTip() { clearTimeout(tipTimer); if (tipEl) tipEl.hidden = true; }
  function showTip(e) {
    if (!tipEl) return;
    const btn = e.target.closest('.tool,.zoom-fab,.lb-btn,[data-full]');
    if (!btn || btn.disabled) return;
    if (e.type === 'focusin' && !btn.matches(':focus-visible')) return;
    const isFull = btn.hasAttribute('data-full');
    const txt = isFull ? btn.getAttribute('data-full') : btn.getAttribute('aria-label');
    if (!txt) return;
    hideTip();
    tipTimer = setTimeout(() => {
      if (!btn.getClientRects().length) return;
      const b = btn.getBoundingClientRect();
      tipEl.textContent = txt;
      tipEl.hidden = false;
      const tw = tipEl.offsetWidth;
      const th = tipEl.offsetHeight;
      const left = Math.max(8, Math.min(innerWidth - tw - 8, isFull ? b.left : b.left + (b.width - tw) / 2));
      const top = b.bottom + th + 12 < innerHeight ? b.bottom + 6 : Math.max(8, b.top - th - 6);
      tipEl.style.left = left + 'px';
      tipEl.style.top = top + 'px';
    }, isFull ? 180 : 300);
  }
  document.addEventListener('pointerover', e => { if (e.pointerType === 'mouse') showTip(e); });
  document.addEventListener('focusin', showTip);
  for (const ev of ['pointerout', 'focusout', 'pointerdown', 'keydown', 'wheel']) {
    document.addEventListener(ev, hideTip);
  }

  // 4. Smooth accordions ([data-acc]) + whole-card direct jump on map pages
  all('[data-acc]').forEach(acc => {
    const trigger = acc.querySelector(':scope > button');
    if (!trigger) return;
    trigger.onclick = () => {
      const open = acc.classList.toggle('open');
      trigger.setAttribute('aria-expanded', String(open));
    };
  });
  all('.lesson-card.is-ready[data-href]').forEach(card => {
    card.addEventListener('click', e => {
      if (e.target.closest('a,button,.card-more')) return;
      if (window.getSelection && String(window.getSelection()).trim()) return;
      const href = card.dataset.href;
      if (!href) return;
      if (e.metaKey || e.ctrlKey) window.open(href, '_blank', 'noopener');
      else location.href = href;
    });
  });

  // 5. Left (Outline) & Right (Library) drawers with persistence + reflow anchor preservation
  const body = document.body;
  const scroller = $('scroller');
  const drawers = { left: $('outline'), right: $('library') };
  const hasLeft = !!drawers.left;
  const hasRight = !!drawers.right;
  let modal = null;

  // Default desktop posture maximizes reading space: left outline open, right article list closed until opened
  const drawerKey = 'edge-ai-drawers-v2';
  const docked = (() => {
    try {
      const raw = JSON.parse(localStorage.getItem(drawerKey) || 'null');
      return {
        left: raw && typeof raw.left === 'boolean' ? raw.left : true,
        right: raw && typeof raw.right === 'boolean' ? raw.right : false,
      };
    } catch {
      return { left: true, right: false };
    }
  })();

  function saveDrawers() {
    try { localStorage.setItem(drawerKey, JSON.stringify(docked)); } catch {}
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
      if (exists) drawers[side].inert = !on;
    }
    const topEl = $('top');
    const mainEl = document.querySelector('main');
    if (topEl) topEl.inert = !!modal;
    if (mainEl) mainEl.inert = !!modal;
  }

  document.addEventListener('keydown', e => { if (e.key === 'Escape') { closeModal(); closePrefs(); } });
  function closeModal() {
    if (!modal) return;
    const side = modal;
    modal = null;
    setDrawers();
    const btn = $(side + 'Btn');
    if (btn) btn.focus({ preventScroll: true });
  }

  for (const side of ['left', 'right']) {
    const btn = $(side + 'Btn');
    if (!btn) continue;
    btn.onclick = () => {
      closePrefs();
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

  // 6. Font-size controls inside unified preferences popover
  if ($('minus') && $('plus')) {
    let size = (() => {
      try {
        const v = Number(localStorage.getItem('edge-ai-fontsize'));
        if (v >= 14 && v <= 22) return v;
      } catch {}
      return mobile.matches ? 16 : 18;
    })();

    function applySize(delta, save = true) {
      size = Math.max(14, Math.min(22, size + delta));
      reflow(() => { document.documentElement.style.setProperty('--size', size + 'px'); });
      const out = $('font');
      if (out) out.textContent = size + ' px';
      $('minus').disabled = size === 14;
      $('plus').disabled = size === 22;
      if (save) {
        try { localStorage.setItem('edge-ai-fontsize', String(size)); } catch {}
      }
    }
    $('minus').onclick = () => applySize(-1);
    $('plus').onclick = () => applySize(1);
    applySize(0, false);
  }

  // Smooth macOS trackpad & Shift+Wheel horizontal scroll on wide tables without triggering history swipe
  all('.table-wrap').forEach(wrap => {
    const update = () => {
      const canScroll = wrap.scrollWidth > wrap.clientWidth + 1;
      wrap.classList.toggle('can-scroll-left', canScroll && wrap.scrollLeft > 2);
      wrap.classList.toggle('can-scroll-right', canScroll && wrap.scrollLeft + wrap.clientWidth < wrap.scrollWidth - 2);
    };
    const observer = new ResizeObserver(update);
    observer.observe(wrap);
    const tbl = wrap.querySelector('table');
    if (tbl) observer.observe(tbl);
    wrap.addEventListener('scroll', update, { passive: true });
    wrap.addEventListener('wheel', e => {
      if (wrap.scrollWidth <= wrap.clientWidth + 1) return;
      const horizontal = Math.abs(e.deltaX) > Math.abs(e.deltaY);
      const shiftWheel = e.shiftKey && Math.abs(e.deltaY) > 0;
      if (!horizontal && !shiftWheel) return;
      const dx = horizontal ? e.deltaX : e.deltaY;
      wrap.scrollLeft += dx;
      e.preventDefault();
      update();
    }, { passive: false });
    update();
  });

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

  // 8. Left Outline collapsible groups + gliding pill + auto-scroll + progress bar (Reader pages)
  const toc = $('toc');
  const tocPill = $('tocPill');
  const outlineDrawer = $('outline');
  if (toc && scroller && outlineDrawer) {
    const pairs = all('a.jump', toc)
      .map(a => [document.getElementById(a.getAttribute('href').slice(1)), a])
      .filter(([node]) => !!node);
    const tocGroups = all('[data-toc-group]', toc);
    const toggleAllBtn = $('tocToggleAll');
    let lastActive = null;
    let clicked = null;
    let frame = 0;
    const reducedMotion = matchMedia('(prefers-reduced-motion: reduce)');

    function visibleLinkFor(link) {
      if (!link) return null;
      const grp = link.closest('[data-toc-group]');
      if (grp && !grp.classList.contains('open') && link.closest('.toc-sub')) {
        return grp.querySelector('.toc-row > a.jump') || link;
      }
      return link;
    }

    function positionPill(link) {
      const vis = visibleLinkFor(link);
      if (!vis || !tocPill) return;
      const tocRect = toc.getBoundingClientRect();
      const linkRect = vis.getBoundingClientRect();
      if (!linkRect.height) return;
      tocPill.style.opacity = '1';
      tocPill.style.height = linkRect.height + 'px';
      tocPill.style.transform = 'translateY(' + (linkRect.top - tocRect.top) + 'px)';
    }
    function ensureOutlineVisible(link) {
      const vis = visibleLinkFor(link);
      if (!vis || !body.classList.contains('left')) return;
      const box = outlineDrawer.getBoundingClientRect();
      const rect = vis.getBoundingClientRect();
      const pad = 54;
      if (rect.top < box.top + pad) {
        outlineDrawer.scrollTo({ top: Math.max(0, outlineDrawer.scrollTop + (rect.top - box.top) - pad), behavior: 'smooth' });
      } else if (rect.bottom > box.bottom - pad) {
        outlineDrawer.scrollTo({ top: outlineDrawer.scrollTop + (rect.bottom - box.bottom) + pad, behavior: 'smooth' });
      }
    }
    function syncToggleAllLabel() {
      if (!toggleAllBtn) return;
      if (!tocGroups.length) { toggleAllBtn.hidden = true; return; }
      const anyOpen = tocGroups.some(g => g.classList.contains('open'));
      toggleAllBtn.textContent = anyOpen ? '收起全部' : '展开全部';
    }
    tocGroups.forEach(grp => {
      const btn = grp.querySelector('.toc-toggle');
      const panel = grp.querySelector('.acc-panel');
      if (btn) {
        btn.onclick = () => {
          const open = grp.classList.toggle('open');
          btn.setAttribute('aria-expanded', String(open));
          syncToggleAllLabel();
          requestAnimationFrame(syncScroll);
        };
      }
      if (panel) panel.addEventListener('transitionend', () => syncScroll());
    });
    if (toggleAllBtn) {
      toggleAllBtn.onclick = () => {
        const shouldOpen = !tocGroups.some(g => g.classList.contains('open'));
        tocGroups.forEach(grp => {
          grp.classList.toggle('open', shouldOpen);
          const btn = grp.querySelector('.toc-toggle');
          if (btn) btn.setAttribute('aria-expanded', String(shouldOpen));
        });
        syncToggleAllLabel();
        requestAnimationFrame(syncScroll);
      };
      syncToggleAllLabel();
    }
    function syncScroll() {
      const max = scroller.scrollHeight - scroller.clientHeight;
      const pct = max > 0 ? Math.min(100, Math.max(0, (scroller.scrollTop / max) * 100)) : 0;
      if ($('progress')) $('progress').style.width = pct.toFixed(1) + '%';
      if (!pairs.length) return;
      const top = scroller.getBoundingClientRect().top;
      const atBottom = max - scroller.scrollTop < 4;
      // Nearby headings and the last screen can share the same scroll position.
      if (!frame && clicked && clicked.top !== scroller.scrollTop) clicked = null;
      const active = clicked ? clicked.pair : atBottom
        ? pairs[pairs.length - 1]
        : pairs.findLast(([n]) => n.getBoundingClientRect().top <= top + 96) || pairs[0];
      const highlightLink = active ? visibleLinkFor(active[1]) : null;
      for (const item of pairs) {
        if (item[1] === highlightLink) item[1].setAttribute('aria-current', 'location');
        else item[1].removeAttribute('aria-current');
      }
      if (highlightLink) {
        positionPill(highlightLink);
        if (highlightLink !== lastActive) {
          lastActive = highlightLink;
          ensureOutlineVisible(highlightLink);
        }
      }
    }
    function stopJump() {
      if (!frame) return;
      cancelAnimationFrame(frame);
      frame = 0;
      clicked = null;
      syncScroll();
    }
    for (const type of ['wheel', 'touchstart', 'pointerdown']) {
      scroller.addEventListener(type, stopJump, { passive: true });
    }
    document.addEventListener('keydown', e => {
      if (['ArrowUp','ArrowDown','PageUp','PageDown','Home','End',' '].includes(e.key)) stopJump();
    });
    function jump(id, animate = false) {
      const node = document.getElementById(id);
      if (!node) return;
      cancelAnimationFrame(frame);
      frame = 0;
      closeModal();
      const start = scroller.scrollTop;
      const target = id === 'intro'
        ? 0
        : start + node.getBoundingClientRect().top - scroller.getBoundingClientRect().top - 16;
      const end = Math.max(0, Math.min(target, scroller.scrollHeight - scroller.clientHeight));
      const pair = pairs.find(([target]) => target === node);
      clicked = pair ? { pair, top: end } : null;
      const distance = Math.abs(end - start);
      const duration = animate && !reducedMotion.matches && distance > 1
        ? Math.min(420, 200 + Math.sqrt(distance) * 3) : 0;
      const began = performance.now();
      function tick(now) {
        const t = duration ? Math.max(0, Math.min(1, (now - began) / duration)) : 1;
        scroller.scrollTop = start + (end - start) * t * (2 - t);
        frame = t < 1 ? requestAnimationFrame(tick) : 0;
        if (!frame && clicked) clicked.top = scroller.scrollTop;
      }
      tick(began);
      syncScroll();
    }
    toc.addEventListener('click', e => {
      const a = e.target.closest('a[href^="#"]');
      if (!a || e.ctrlKey || e.metaKey || e.shiftKey || e.altKey) return;
      // Use the same literal ID as the outline index. URL.hash encodes Chinese characters.
      e.preventDefault();
      jump(a.getAttribute('href').slice(1), true);
    });
    scroller.addEventListener('scroll', syncScroll, { passive: true });
    new ResizeObserver(syncScroll).observe(toc);
    addEventListener('resize', syncScroll);
    window.addEventListener('load', () => { if (location.hash) jump(decodeURIComponent(location.hash.slice(1))); readPosition(scroller); syncScroll(); });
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
    lb.inert = true;
    let lbIdx = 0;
    let lbReturn = null;
    const canvas = $('lbCanvas');
    let magnification = 1;
    let baseW = 0;
    let baseH = 0;
    const fingers = new Map();

    // Compute exact fit-to-viewport dimensions so 100% displays full height & width at once
    function computeFit() {
      const img = canvas.firstChild;
      if (!img) return;
      const nw = img.naturalWidth || 1400;
      const nh = img.naturalHeight || 700;
      const cw = Math.max(120, canvas.clientWidth - 4);
      const ch = Math.max(120, canvas.clientHeight - 4);
      const s = Math.min(cw / nw, ch / nh);
      baseW = Math.max(1, Math.round(nw * s));
      baseH = Math.max(1, Math.round(nh * s));
    }
    function applyZoomDims() {
      const img = canvas.firstChild;
      if (!img || !baseW || !baseH) return;
      img.style.width = Math.round(baseW * magnification) + 'px';
      img.style.height = Math.round(baseH * magnification) + 'px';
    }
    function zoom(value, x = canvas.clientWidth/2, y = canvas.clientHeight/2) {
      const target = Math.min(6, Math.max(1, value));
      const ratio = target / magnification;
      const left = (canvas.scrollLeft + x) * ratio - x;
      const top = (canvas.scrollTop + y) * ratio - y;
      magnification = target;
      applyZoomDims();
      if (magnification <= 1) {
        canvas.scrollLeft = 0;
        canvas.scrollTop = 0;
      } else {
        canvas.scrollLeft = left;
        canvas.scrollTop = top;
      }
      canvas.style.cursor = magnification > 1 ? 'grab' : 'zoom-in';
      $('scale').textContent = Math.round(magnification * 100) + '%';
      $('zoomOut').disabled = magnification <= 1;
      $('zoomIn').disabled = magnification >= 6;
    }
    $('zoomIn').onclick = () => zoom(magnification * 1.4);
    $('zoomOut').onclick = () => zoom(magnification / 1.4);
    $('fit').onclick = () => { computeFit(); zoom(1); };
    canvas.ondblclick = e => {
      const r = canvas.getBoundingClientRect();
      zoom(magnification > 1 ? 1 : 2.2, e.clientX - r.left, e.clientY - r.top);
    };
    let lastTap = null;
    canvas.onpointerdown = e => {
      if (e.pointerType === 'touch') {
        if (fingers.size) lastTap = null;
        else if (lastTap && e.timeStamp - lastTap.timeStamp < 320 &&
          Math.hypot(e.clientX - lastTap.clientX, e.clientY - lastTap.clientY) < 24) {
          canvas.ondblclick(e);
          lastTap = null;
        } else lastTap = e;
      }
      canvas.setPointerCapture(e.pointerId);
      fingers.set(e.pointerId, e);
    };
    canvas.onpointermove = e => {
      const old = fingers.get(e.pointerId);
      if (old && lastTap && Math.hypot(e.clientX - lastTap.clientX, e.clientY - lastTap.clientY) > 16) lastTap = null;
      if (!old) return;
      fingers.set(e.pointerId, e);
      if (fingers.size === 2) {
        const other = Array.from(fingers.values()).find(ev => ev !== e);
        const distance = ev => Math.hypot(ev.clientX - other.clientX, ev.clientY - other.clientY);
        const r = canvas.getBoundingClientRect();
        zoom(magnification * distance(e) / Math.max(1, distance(old)), (e.clientX + other.clientX) / 2 - r.left, (e.clientY + other.clientY) / 2 - r.top);
      } else canvas.scrollBy(old.clientX - e.clientX, old.clientY - e.clientY);
    };
    canvas.onlostpointercapture = e => fingers.delete(e.pointerId);
    function renderLb(idx) {
      lbIdx = (idx + diagrams.length) % diagrams.length;
      const item = diagrams[lbIdx];
      const titleEl = $('lbTitle');
      titleEl.textContent = item.title;
      titleEl.setAttribute('data-full', item.caption || item.title);
      $('lbCount').textContent = (lbIdx + 1) + ' / ' + diagrams.length;
      const img = document.createElement('img');
      img.alt = item.media.alt;
      img.onload = () => { computeFit(); zoom(1); };
      img.src = item.media.src;
      canvas.replaceChildren(img);
      if (img.complete && img.naturalWidth) { computeFit(); zoom(1); }
      $('lbPrev').disabled = diagrams.length <= 1;
      $('lbNext').disabled = diagrams.length <= 1;
    }
    addEventListener('resize', () => {
      if (lb.classList.contains('open')) { computeFit(); applyZoomDims(); }
    });
    function openLb(idx, trigger) {
      pauseAllWidgets();
      lbReturn = trigger || null;
      lb.inert = false;
      lb.classList.add('open');
      lb.setAttribute('aria-hidden', 'false');
      renderLb(idx);
      requestAnimationFrame(() => { computeFit(); zoom(1); });
      $('lbClose').focus({ preventScroll: true });
    }
    function closeLb() {
      lb.inert = true;
      fingers.clear();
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
      if (e.key === 'Tab') {
        const buttons = all('button:not(:disabled)',lb);
        const index = buttons.indexOf(document.activeElement);
        e.preventDefault();
        buttons[(index + (e.shiftKey ? -1 : 1) + buttons.length) % buttons.length].focus();
      }
      if (e.key === 'Escape') { e.stopPropagation(); closeLb(); }
      if (e.key === 'ArrowLeft' && diagrams.length > 1) renderLb(lbIdx - 1);
      if (e.key === 'ArrowRight' && diagrams.length > 1) renderLb(lbIdx + 1);
    });
  }
})();
