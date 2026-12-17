(function init005Widgets(){
  // ===== Widget 1: 7-step KV-Cache Trace Animation (3 modes: cached / plain / broken) =====
  const tokensBase = [...'我爱北京的秋天'];
  const tokensMut  = [...'我去北京的秋天'];
  const keysBase   = [[0,1],[1,1],[2,0],[0,2],[1,0],[1,2],[2,1]];
  const valsBase   = [[1,0],[0,1],[2,1],[1,2],[1,1],[0,2],[2,0]];
  // When Pos 2 changes ('爱' -> '去'), Pos 1 stays identical, Pos 2..7 K/V cascade-change
  const keysMut    = [[0,1],[2,1],[1,1],[0,1],[2,0],[0,2],[1,1]];
  const valsMut    = [[1,0],[1,1],[1,2],[2,1],[0,1],[1,1],[2,1]];
  const queries    = [[1,0],[0,1],[1,1],[1,0],[0,1],[1,1],[1,0]];

  function computeAttn(n, keys) {
    const [qa, qb] = queries[n - 1];
    const scores = keys.slice(0, n).map(([kx, ky]) => qa * kx + qb * ky);
    const exps = scores.map(Math.exp);
    const sum = exps.reduce((a, b) => a + b, 0);
    return { scores, weights: exps.map(e => e / sum) };
  }

  let curStep = 4;
  let mode = 'cached'; // 'cached' | 'plain' | 'broken'
  const traceRoot = $('widget-kv-trace');
  const grid = $('kvGrid');

  function buildGridOnce() {
    if (grid.children.length) return;
    const labels = ['位置', '', 'K', 'V', '得分', '权重'];
    for (let r = 0; r < labels.length; r++) {
      const axis = document.createElement('div');
      axis.className = 'kv-axis';
      axis.textContent = labels[r];
      grid.append(axis);
      for (let i = 0; i < tokensBase.length; i++) {
        const cell = document.createElement('div');
        if (r === 1) cell.innerHTML = icon('arrow');
        if (r === 5) cell.innerHTML = '<div class="kv-stem"><i></i></div><span></span>';
        grid.append(cell);
      }
    }
  }

  function renderTrace(step, animate) {
    curStep = step;
    buildGridOnce();
    const isBroken = mode === 'broken';
    const tokens = isBroken ? tokensMut : tokensBase;
    const keys   = isBroken ? keysMut   : keysBase;
    const vals   = isBroken ? valsMut   : valsBase;
    const { scores, weights } = computeAttn(step, keys);
    const cell = (row, col) => grid.children[8 * row + col + 1];

    tokens.forEach((tok, i) => {
      const active = i < step;
      let state = 'blank';
      if (active) {
        if (mode === 'cached') state = i === step - 1 ? 'fresh' : 'saved';
        else if (mode === 'plain') state = 'fresh';
        else state = i === 0 ? 'saved' : 'broken';
      }
      const needsCompute = state === 'fresh' || state === 'broken';
      const enter = needsCompute && animate ? ' kv-enter' : '';

      const tokCell = cell(0, i);
      tokCell.textContent = tok;
      let tokCls = 'kv-tok';
      if (!active) tokCls += ' gone';
      else if (isBroken && i === 1) tokCls += ' mut';
      else if (i === step - 1) tokCls += ' here';
      tokCell.className = tokCls;

      const arrCell = cell(1, i);
      arrCell.className = 'kv-arrow' + (state === 'broken' ? ' broken' : '') + enter;
      arrCell.style.visibility = needsCompute ? 'visible' : 'hidden';

      for (const r of [2, 3]) {
        const c = cell(r, i);
        c.className = 'kv-vec ' + state + enter;
        c.textContent = active ? (r === 2 ? keys : vals)[i].join(mobile.matches ? '\n' : '  ') : '·';
      }
      const sc = cell(4, i);
      sc.className = 'kv-axis';
      sc.textContent = active ? scores[i] : '–';

      const w = cell(5, i);
      w.className = 'kv-weight';
      const stem = w.querySelector('.kv-stem');
      stem.className = 'kv-stem' + (isBroken && active && i >= 1 ? ' broken' : '');
      stem.querySelector('i').style.setProperty('--bar', ((weights[i] || 0) * 100).toFixed(1) + '%');
      w.querySelector('span').textContent = active ? Math.round(weights[i] * 100) + '%' : '–';
    });

    const reused = mode === 'cached' ? step - 1 : mode === 'plain' ? 0 : 1;
    const writes = mode === 'cached' ? 1 : mode === 'plain' ? step : Math.max(0, step - 1);
    const total  = mode === 'cached' ? step : mode === 'plain' ? (step * (step + 1)) / 2 : (step === 1 ? 1 : 2 * step - 1);

    $('kvWord').textContent = tokens[step - 1];
    $('kvQvec').textContent = 'q = [' + queries[step - 1].join(', ') + ']';
    $('kvReused').textContent = String(reused);
    $('kvWrites').textContent = String(writes);
    $('kvReads').textContent  = String(step);
    $('kvTotal').textContent  = String(total);

    $('kvCached').setAttribute('aria-pressed', String(mode === 'cached'));
    $('kvPlain').setAttribute('aria-pressed',  String(mode === 'plain'));
    $('kvBroken').setAttribute('aria-pressed', String(mode === 'broken'));

    if (mode === 'cached') {
      $('kvNote').textContent = step === 1
        ? '第 1 步「我」（有缓存）：首个位置无历史可复用，新算 1 对 K/V 并写入槽位 1。'
        : `第 ${step} 步「${tokens[step - 1]}」（有缓存·追加）：左侧 ${step - 1} 槽直接沿用蓝格旧 KV，仅新算绿色 1 对；但当前查询 q 仍须读取全部 ${step} 槽计算注意力权重。`;
    } else if (mode === 'plain') {
      $('kvNote').textContent =
        `第 ${step} 步「${tokens[step - 1]}」（无缓存·全算）：被迫把 1..${step} 全部重算，本步新算 ${step} 对（累计 ${total} 对），但底部注意力权重与有缓存 100% 相同。`;
    } else {
      $('kvNote').textContent = step === 1
        ? '仅看第 1 槽「我」：位于改动点左侧，未受影响，旧 KV 100% 命中复用（重算 0 对）。'
        : `把第 2 字从「爱」改成「去」后（前 ${step} 格）：仅第 1 槽「我」可保留，第 2..${step} 槽全部标红作废并重算 ${step - 1} 对 KV，底部权重也随之改变！`;
    }
  }

  const stepper = bindStepper({
    root: traceRoot,
    count: tokensBase.length,
    start: 4,
    intervalMs: 1450,
    onStep: renderTrace,
  });
  $('kvCached').onclick = () => { mode = 'cached'; stepper.move(curStep); };
  $('kvPlain').onclick  = () => { mode = 'plain';  stepper.move(curStep); };
  $('kvBroken').onclick = () => { mode = 'broken'; stepper.move(curStep); };
  mobile.addEventListener('change', () => renderTrace(curStep, false));

  // ===== Widget 2: Mobile KV, Decode Bandwidth & Whole-Process Memory Budget Sandbox =====
  const presets = {
    '1.5b': { layers: 28, heads: 2,  dim: 128, prec: 2, ctx: 8192, weight: 1075, len: 2048 },
    '3b':   { layers: 28, heads: 8,  dim: 128, prec: 2, ctx: 8192, weight: 1946, len: 2048 },
    'half': { layers: 28, heads: 4,  dim: 128, prec: 2, ctx: 8192, weight: 1946, len: 4096 },
    '7b':   { layers: 28, heads: 4,  dim: 128, prec: 2, ctx: 8192, weight: 4506, len: 2048 },
    'mha':  { layers: 28, heads: 24, dim: 128, prec: 2, ctx: 8192, weight: 1946, len: 2048 },
  };
  const OVERHEAD_MIB = 480; // Prefill scratch (256) + Host runtime (224)
  const PHONE_BW_GIBS = 40; // Reference mobile LPDDR effective bandwidth (GiB/s)
  const fmtInt = x => Math.round(x).toLocaleString('en-US');
  const fmtMib = m => m >= 1024 ? (m / 1024).toFixed(2) + ' GiB' : m.toFixed(0) + ' MiB';

  const bEls = {
    layers: $('bLayers'), heads: $('bHeads'), dim: $('bDim'),
    prec: $('bPrec'), ctx: $('bCtx'), weight: $('bWeight'), len: $('bLen'),
  };

  function markPreset(activeKey) {
    all('.preset-btn').forEach(btn => btn.setAttribute('aria-pressed', String(btn.dataset.preset === activeKey)));
  }

  function updateBudget(activePreset = null) {
    if (activePreset !== undefined) markPreset(activePreset);
    const L = +bEls.layers.value;
    const H = +bEls.heads.value;
    const D = +bEls.dim.value;
    const B = +bEls.prec.value;
    const nCtx = +bEls.ctx.value;
    const wMib = +bEls.weight.value;

    bEls.len.max = String(nCtx);
    if (+bEls.len.value > nCtx) bEls.len.value = String(nCtx);
    paintRange(bEls.len);
    const seqLen = +bEls.len.value;

    const bytesPerTok = 2 * L * H * D * B;
    const usedKvMib = (bytesPerTok * seqLen) / 1048576;
    const capKvMib  = (bytesPerTok * nCtx) / 1048576;
    const freeKvMib = Math.max(0, capKvMib - usedKvMib);
    const totalMib  = wMib + capKvMib + OVERHEAD_MIB;

    // Decode per-token bandwidth readout: Weight + Effective KV
    const readMib = wMib + usedKvMib;
    const readGib = readMib / 1024;
    const kvSharePct = (usedKvMib / readMib) * 100;
    const estTokS = PHONE_BW_GIBS / readGib;

    $('bLenOut').textContent = `${fmtInt(seqLen)} / ${fmtInt(nCtx)} Tokens (${Math.round((seqLen / nCtx) * 100)}%)`;
    $('bFormula').innerHTML =
      `单 Token 有效 KV = 2 × ${L} × ${H} × ${D} × ${B} = <b>${fmtInt(bytesPerTok)} B</b> (${(bytesPerTok / 1024).toFixed(1)} KiB/Token)<br>` +
      `有效写入 (${fmtInt(seqLen)} Token)：<b>${fmtMib(usedKvMib)}</b> ｜ 静态预留上限 (${fmtInt(nCtx)} Token)：<b>${fmtMib(capKvMib)}</b><br>` +
      `Decode 每吐 1 字总搬运 = 权重 + 有效 KV = <span class="bw-hi">${readGib.toFixed(2)} GiB</span>（KV 占 <b>${kvSharePct.toFixed(1)}%</b>，按 40 GiB/s 估 ≈ <b>${estTokS.toFixed(1)} tok/s</b>）`;

    $('bTotalOut').textContent = `合计约 ${fmtMib(totalMib)}`;
    $('lgW').textContent = fmtMib(wMib);
    $('lgU').textContent = fmtMib(usedKvMib);
    $('lgR').textContent = fmtMib(freeKvMib);

    $('sbW').style.width = ((wMib / totalMib) * 100).toFixed(2) + '%';
    $('sbU').style.width = ((usedKvMib / totalMib) * 100).toFixed(2) + '%';
    $('sbR').style.width = ((freeKvMib / totalMib) * 100).toFixed(2) + '%';
    $('sbO').style.width = ((OVERHEAD_MIB / totalMib) * 100).toFixed(2) + '%';

    const tiers = [
      { name: '6 GB 入门安卓机', safe: 1650, limit: 2100 },
      { name: '8 GB 主流安卓机', safe: 2600, limit: 3200 },
      { name: '12 GB 旗舰安卓机', safe: 4400, limit: 5400 },
    ];
    $('bTiers').innerHTML = tiers.map(t => {
      const cls = totalMib <= t.safe ? 'tier-ok' : totalMib <= t.limit ? 'tier-warn' : 'tier-bad';
      const msg = totalMib <= t.safe
        ? '余量可控：常规问答较稳'
        : totalMib <= t.limit
          ? '水位偏紧：切后台或长 Prefill 易被杀'
          : '超载高危：大概率触发系统 LMK 强杀';
      return `<div class="tier-card ${cls}"><b>${t.name}</b>${msg}</div>`;
    }).join('');
  }

  function applyPreset(key) {
    const p = presets[key];
    bEls.layers.value = String(p.layers);
    bEls.heads.value  = String(p.heads);
    bEls.dim.value    = String(p.dim);
    bEls.prec.value   = String(p.prec);
    bEls.ctx.value    = String(p.ctx);
    bEls.weight.value = String(p.weight);
    bEls.len.max      = String(p.ctx);
    bEls.len.value    = String(p.len);
    updateBudget(key);
  }

  all('.preset-btn').forEach(btn => {
    btn.onclick = () => applyPreset(btn.dataset.preset);
  });
  Object.values(bEls).forEach(el => {
    el.oninput = () => updateBudget(null);
  });
  $('bReset').onclick = () => applyPreset('3b');
  applyPreset('3b');
})();
