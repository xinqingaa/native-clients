(function init006Widgets(){
  // ===== Widget 1: Outlier Catastrophe & Group-wise Quantization Lab =====
  const BASE_WEIGHTS = [-0.63, -0.28, 0.14, 0.56, -0.49, 0.21, 0.42, 0.70];
  const SKEW_WEIGHTS = [0.20, 0.49, 0.91, 1.40, 0.25, 0.62, 1.08, 1.36];

  const qState = {
    bits: 4,         // 4 | 8
    asym: false,     // false (symmetric) | true (asymmetric)
    groupSize: 8,    // 8 | 4
    skewMode: false, // false (base + slider) | true (skewed positive demo)
    outlierVal: 7.0,
    preset: 'disaster',
  };

  function quantizeSlice(vals, bits, asym) {
    if (!asym) {
      const qmax = (1 << (bits - 1)) - 1; // 7 for INT4, 127 for INT8
      const amax = Math.max(...vals.map(Math.abs), 1e-6);
      const scale = amax / qmax;
      return {
        scale,
        minVal: -amax,
        maxVal: amax,
        qmin: -qmax,
        qmax,
        items: vals.map(w => {
          const q = Math.max(-qmax, Math.min(qmax, Math.round(w / scale)));
          const r = q * scale;
          return { w, q, r, err: Math.abs(r - w), scale };
        }),
      };
    } else {
      const levels = (1 << bits) - 1; // 15 for INT4, 255 for INT8
      const minVal = Math.min(...vals);
      const maxVal = Math.max(...vals);
      const span = Math.max(maxVal - minVal, 1e-6);
      const scale = span / levels;
      return {
        scale,
        minVal,
        maxVal,
        qmin: 0,
        qmax: levels,
        items: vals.map(w => {
          const q = Math.max(0, Math.min(levels, Math.round((w - minVal) / scale)));
          const r = minVal + q * scale;
          return { w, q, r, err: Math.abs(r - w), scale };
        }),
      };
    }
  }

  function renderRulerSvg(groups) {
    const W = 760;
    const H = 150;
    const padL = 108;
    const padR = 26;
    const trackW = W - padL - padR;

    const rows = groups.length === 1
      ? [{ g: groups[0], y: 78, title: '全局共尺', idxOffset: 0, color: '#2c5aa0' }]
      : [
          { g: groups[0], y: 44, title: '第 1 组 [0..3]', idxOffset: 0, color: '#006d64' },
          { g: groups[1], y: 112, title: '第 2 组 [4..7]', idxOffset: 4, color: '#c23342' },
        ];

    const parts = [`<svg viewBox="0 0 ${W} ${H}" preserveAspectRatio="xMidYMid meet" aria-hidden="true">`];

    rows.forEach(row => {
      const { g, y, title, idxOffset, color } = row;
      const lo = g.minVal;
      const hi = g.maxVal;
      const span = Math.max(hi - lo, 1e-6);
      const mapX = v => padL + ((v - lo) / span) * trackW;

      parts.push(`<text x="8" y="${y + 4}" font-size="11.5" font-weight="700" fill="${color}" font-family="-apple-system,BlinkMacSystemFont,sans-serif">${title}</text>`);
      parts.push(`<line x1="${padL}" y1="${y}" x2="${W - padR}" y2="${y}" stroke="currentColor" stroke-opacity="0.32" stroke-width="2"/>`);

      // Draw quantization ticks (all 15/16 for INT4, sampled ticks for INT8)
      const totalLevels = g.qmax - g.qmin;
      const stepTick = totalLevels <= 16 ? 1 : 16;
      for (let q = g.qmin; q <= g.qmax; q += stepTick) {
        const val = qState.asym ? g.minVal + q * g.scale : q * g.scale;
        const x = mapX(val);
        const isZero = !qState.asym && q === 0;
        const th = isZero ? 11 : 6;
        parts.push(`<line x1="${x.toFixed(1)}" y1="${y - th}" x2="${x.toFixed(1)}" y2="${y + th}" stroke="currentColor" stroke-opacity="${isZero ? '0.65' : '0.28'}" stroke-width="${isZero ? '2' : '1.2'}"/>`);
      }

      // Range end labels
      parts.push(`<text x="${padL}" y="${y + 24}" font-size="10.5" fill="currentColor" fill-opacity="0.6" font-family="ui-monospace,monospace">${lo.toFixed(2)}</text>`);
      if (!qState.asym) {
        const zx = mapX(0);
        parts.push(`<text x="${zx.toFixed(1)}" y="${y + 24}" text-anchor="middle" font-size="10.5" font-weight="700" fill="currentColor" fill-opacity="0.72" font-family="ui-monospace,monospace">0</text>`);
      }
      parts.push(`<text x="${W - padR}" y="${y + 24}" text-anchor="end" font-size="10.5" fill="currentColor" fill-opacity="0.6" font-family="ui-monospace,monospace">${hi.toFixed(2)}</text>`);

      // Scale badge
      parts.push(`<text x="${W - padR}" y="${y - 16}" text-anchor="end" font-size="11" font-weight="700" fill="${color}" font-family="ui-monospace,monospace">Scale = ${g.scale.toFixed(3)}</text>`);

      // Error segments + original solid dots + reconstructed hollow rings
      g.items.forEach((it, localIdx) => {
        const globalIdx = idxOffset + localIdx;
        const isOut = !qState.skewMode && globalIdx === 7 && qState.outlierVal >= 2.0;
        const xW = mapX(it.w);
        const xR = mapX(it.r);
        if (Math.abs(xR - xW) > 1.2) {
          parts.push(`<line x1="${xW.toFixed(1)}" y1="${y}" x2="${xR.toFixed(1)}" y2="${y}" stroke="#d97706" stroke-width="3" stroke-opacity="0.85"/>`);
        }
        parts.push(`<circle cx="${xW.toFixed(1)}" cy="${y}" r="${isOut ? 6 : 4.6}" fill="${isOut ? '#c23342' : '#2c5aa0'}"/>`);
        parts.push(`<circle cx="${xR.toFixed(1)}" cy="${y}" r="6.8" fill="none" stroke="${(!qState.asym && it.q === 0 && Math.abs(it.w) > 0.05) ? '#c23342' : '#d97706'}" stroke-width="2"/>`);
      });
    });

    parts.push('</svg>');
    $('qRulerStage').innerHTML = parts.join('');
  }

  function renderOutlierLab() {
    const arr = qState.skewMode
      ? SKEW_WEIGHTS.slice()
      : BASE_WEIGHTS.map((v, i) => (i === 7 ? qState.outlierVal : v));

    const groups = qState.groupSize === 8
      ? [quantizeSlice(arr, qState.bits, qState.asym)]
      : [
          quantizeSlice(arr.slice(0, 4), qState.bits, qState.asym),
          quantizeSlice(arr.slice(4, 8), qState.bits, qState.asym),
        ];

    const flat = groups.flatMap(g => g.items);
    const first7 = flat.slice(0, 7);
    const mae7 = first7.reduce((s, it) => s + it.err, 0) / first7.length;
    const zeroCnt = !qState.asym
      ? first7.filter(it => it.q === 0 && Math.abs(it.w) > 0.05).length
      : 0;

    // Update buttons & slider
    all('.q-pbtn').forEach(b => b.setAttribute('aria-pressed', String(b.dataset.qpreset === qState.preset)));
    $('qBit4').setAttribute('aria-pressed', String(qState.bits === 4));
    $('qBit8').setAttribute('aria-pressed', String(qState.bits === 8));
    $('qSym').setAttribute('aria-pressed', String(!qState.asym));
    $('qAsym').setAttribute('aria-pressed', String(qState.asym));
    $('qGrp8').setAttribute('aria-pressed', String(qState.groupSize === 8));
    $('qGrp4').setAttribute('aria-pressed', String(qState.groupSize === 4));

    const slider = $('qOutlier');
    slider.disabled = qState.skewMode;
    slider.value = String(qState.outlierVal.toFixed(1));
    paintRange(slider);
    $('qOutlierOut').textContent = qState.skewMode
      ? '当前为全正偏斜对照组（可切对称/非对称对比）'
      : `w[7] = +${qState.outlierVal.toFixed(2)}（相对正常值 ${(qState.outlierVal / 0.7).toFixed(1)}×）`;

    renderRulerSvg(groups);

    $('qCards').innerHTML = flat.map((it, i) => {
      const isOut = !qState.skewMode && i === 7 && qState.outlierVal >= 2.0;
      const isWiped = !qState.asym && i < 7 && it.q === 0 && Math.abs(it.w) > 0.05;
      const grpCls = qState.groupSize === 4 ? (i < 4 ? ' grp-a' : ' grp-b') : '';
      const cls = 'q-card' + grpCls + (isOut ? ' is-outlier' : isWiped ? ' is-zero' : '');
      return (
        `<div class="${cls}">` +
          `<span class="qc-idx">#${i}${isOut ? ' 离群' : ''}</span>` +
          `<span class="qc-w">${it.w >= 0 ? '+' : ''}${it.w.toFixed(2)}</span>` +
          `<span class="qc-q">q=${it.q}</span>` +
          `<span class="qc-r">w'=${it.r >= 0 ? '+' : ''}${it.r.toFixed(2)}</span>` +
          `<span class="qc-e">${isWiped ? '抹零' : 'Δ' + it.err.toFixed(2)}</span>` +
        `</div>`
      );
    }).join('');

    const maeEl = $('qMae7');
    maeEl.textContent = mae7.toFixed(3);
    maeEl.parentElement.className = 'q-stat ' + (mae7 > 0.15 ? 'stat-bad' : mae7 < 0.05 ? 'stat-ok' : '');

    const zEl = $('qZeroCnt');
    zEl.textContent = qState.asym ? '0 个（非对称无零坍缩）' : `${zeroCnt} / 7 个`;
    zEl.parentElement.className = 'q-stat ' + (zeroCnt >= 3 ? 'stat-bad' : zeroCnt === 0 ? 'stat-ok' : '');

    $('qScaleOut').textContent = groups.length === 1
      ? groups[0].scale.toFixed(3)
      : `${groups[0].scale.toFixed(3)} / ${groups[1].scale.toFixed(3)}`;

    const paramsPerRuler = qState.asym ? 2 : 1;
    $('qRulerCnt').textContent = `${groups.length} 组 × ${paramsPerRuler} 参数 (${groups.length * paramsPerRuler} 个 FP16)`;

    // Dynamic explanation
    if (qState.skewMode) {
      $('qNote').textContent = qState.asym
        ? `偏斜全正数 + 非对称 INT${qState.bits}：全部刻度精准铺在 [min, max] 区间，前 7 项平均误差仅 ${mae7.toFixed(3)}，没有浪费一半负数刻度。`
        : `偏斜全正数 + 对称 INT${qState.bits}：0 强行居中导致整整一半负数刻度全部闲置，Scale 被迫放大一倍以上，前 7 项平均误差升至 ${mae7.toFixed(3)}——切到“非对称”立刻对比！`;
    } else if (qState.outlierVal >= 2.0 && qState.groupSize === 8 && qState.bits === 4) {
      $('qNote').textContent =
        `灾难复现：仅第 8 个权重拉到 +${qState.outlierVal.toFixed(1)}，全局共尺被迫放大到 Scale=${groups[0].scale.toFixed(2)}，前 7 个普通权重平均误差飙升至 ${mae7.toFixed(3)}${zeroCnt ? `（其中 ${zeroCnt} 个被直接抹成 0）` : ''}！点击“3. 分组量化救场”把离群值关进第 2 组。`;
    } else if (qState.outlierVal >= 2.0 && qState.groupSize === 4) {
      const grpAMae = groups[0].items.reduce((s, it) => s + it.err, 0) / 4;
      $('qNote').textContent =
        `分组隔离生效：第 1 组 [0..3] 拿到独立细尺 Scale=${groups[0].scale.toFixed(3)}，平均误差暴降至 ${grpAMae.toFixed(3)}（零抹零）；离群值 +${qState.outlierVal.toFixed(1)} 被锁死在第 2 组单间里，真实模型里 99% 以上普通块就此获救。`;
    } else if (qState.bits === 8) {
      $('qNote').textContent =
        `INT8（256 格）粒度比 INT4 细 16 倍：即便存在 +${qState.outlierVal.toFixed(1)} 离群值，刻度依然细至 ${groups[0].scale.toFixed(3)}，前 7 项平均误差仅 ${mae7.toFixed(3)}——代价是存储体积与带宽占用翻倍。`;
    } else {
      $('qNote').textContent =
        `正常分布下（无离群值），INT4 全局 Scale 仅 ${groups[0].scale.toFixed(3)}，前 7 项平均误差仅 ${mae7.toFixed(3)}，几乎保留了全部细节。试着向右拖动滑块放大第 8 个权重！`;
    }
  }

  function applyQPreset(name) {
    qState.preset = name;
    if (name === 'normal') {
      qState.skewMode = false; qState.bits = 4; qState.asym = false; qState.groupSize = 8; qState.outlierVal = 0.7;
    } else if (name === 'disaster') {
      qState.skewMode = false; qState.bits = 4; qState.asym = false; qState.groupSize = 8; qState.outlierVal = 7.0;
    } else if (name === 'grouped') {
      qState.skewMode = false; qState.bits = 4; qState.asym = false; qState.groupSize = 4; qState.outlierVal = 7.0;
    } else if (name === 'int8') {
      qState.skewMode = false; qState.bits = 8; qState.asym = false; qState.groupSize = 8; qState.outlierVal = 7.0;
    } else if (name === 'skew') {
      qState.skewMode = true; qState.bits = 4; qState.asym = true; qState.groupSize = 8;
    }
    renderOutlierLab();
  }

  all('.q-pbtn').forEach(b => { b.onclick = () => applyQPreset(b.dataset.qpreset); });
  $('qBit4').onclick = () => { qState.bits = 4; qState.preset = null; renderOutlierLab(); };
  $('qBit8').onclick = () => { qState.bits = 8; qState.preset = null; renderOutlierLab(); };
  $('qSym').onclick  = () => { qState.asym = false; qState.preset = null; renderOutlierLab(); };
  $('qAsym').onclick = () => { qState.asym = true; qState.preset = null; renderOutlierLab(); };
  $('qGrp8').onclick = () => { qState.groupSize = 8; qState.preset = null; renderOutlierLab(); };
  $('qGrp4').onclick = () => { qState.groupSize = 4; qState.preset = null; renderOutlierLab(); };
  $('qOutlier').oninput = e => { qState.skewMode = false; qState.outlierVal = +e.target.value; qState.preset = null; renderOutlierLab(); };
  $('qReset').onclick = () => applyQPreset('disaster');
  applyQPreset('disaster');

  // ===== Widget 2: Quant Profile, Dequant Overhead & KV Tradeoff Bench =====
  const MODELS = {
    '1.5b': { params: 1.5e9, layers: 28, kvHeads: 2, headDim: 128 },
    '3b':   { params: 3.0e9, layers: 28, kvHeads: 8, headDim: 128 },
    '7b':   { params: 7.0e9, layers: 28, kvHeads: 4, headDim: 128 },
  };
  // Teaching model: pureBits (raw weight bits), totalBpw (with headers/mixed layers),
  // dqMsPerB (relative dequant compute ms per 1B params on mobile CPU), prefillLabel, qualRisk
  const QUANTS = {
    fp16:   { label: 'FP16',   pureBits: 16.0, totalBpw: 16.00, dqMsPerB: 0.4,  prefill: '1.00×（基准无解包）', risk: 'ok',   qMsg: '原版无损精度基准，但手机内存和带宽完全吃不消' },
    q8_0:   { label: 'Q8_0',   pureBits: 8.0,  totalBpw: 8.50,  dqMsPerB: 1.2,  prefill: '0.96×（极轻解包）',   risk: 'ok',   qMsg: '几乎无损质量，但 3B 以上在 8 GB 手机偏挤' },
    q4_k_m: { label: 'Q4_K_M', pureBits: 4.0,  totalBpw: 4.85,  dqMsPerB: 4.2,  prefill: '0.88×（超级块解包）', risk: 'ok',   qMsg: '手机端侧综合最稳甜点：体积砍 70%，智商损失极小' },
    q4_0:   { label: 'Q4_0',   pureBits: 4.0,  totalBpw: 4.50,  dqMsPerB: 2.2,  prefill: '0.94×（规整点积快）', risk: 'ok',   qMsg: '字节规整、硬件整数点积极快，精度略逊于 Q4_K_M' },
    q3_k_m: { label: 'Q3_K_M', pureBits: 3.0,  totalBpw: 3.90,  dqMsPerB: 9.8,  prefill: '0.72×（跨字节拆包慢）', risk: 'warn', qMsg: '轻度掉点区：复杂逻辑/代码开始不稳，建议找 imatrix 版' },
    q2_k:   { label: 'Q2_K',   pureBits: 2.0,  totalBpw: 3.10,  dqMsPerB: 15.5, prefill: '0.58×（重度解包拖慢）', risk: 'bad',  qMsg: '断崖高危区：小模型极易胡言乱语、漏约束，且重解包拖垮速度' },
  };
  const KV_MODES = {
    fp16: { label: 'FP16', bytes: 2.0,    dqExtraMs: 0.2, risk: 'ok',   msg: '无损基准，但长上下文很吃内存和读取带宽' },
    q8_0: { label: 'q8_0', bytes: 34/32,  dqExtraMs: 1.0, risk: 'ok',   msg: '长对话首选甜点：内存与读取带宽近乎腰斩、几乎无感掉点' },
    q4_0: { label: 'q4_0', bytes: 18/32,  dqExtraMs: 2.4, risk: 'warn', msg: '4-bit 省出 72% 缓存，但精确数字/代码/长文检索容易偏移' },
  };
  const QB_PRESETS = {
    sweet:  { model: '3b', quant: 'q4_k_m', kv: 'q8_0', ctx: 8192, bw: 40 },
    fp16:   { model: '3b', quant: 'fp16',   kv: 'fp16', ctx: 8192, bw: 40 },
    q2trap: { model: '3b', quant: 'q2_k',   kv: 'fp16', ctx: 8192, bw: 40 },
    q4fast: { model: '3b', quant: 'q4_0',   kv: 'q8_0', ctx: 8192, bw: 40 },
    '7b':   { model: '7b', quant: 'q4_k_m', kv: 'q8_0', ctx: 8192, bw: 50 },
  };

  const HOST_MIB = 480;
  const MiB = 1048576;
  const fmtMib = m => m >= 1024 ? (m / 1024).toFixed(2) + ' GiB' : m.toFixed(0) + ' MiB';

  const qbEls = {
    model: $('qbModel'), quant: $('qbQuant'), kv: $('qbKv'), ctx: $('qbCtx'), bw: $('qbBw'),
  };

  function updateBench(activePreset = null) {
    if (activePreset !== undefined) {
      all('.qb-pbtn').forEach(b => b.setAttribute('aria-pressed', String(b.dataset.qbpreset === activePreset)));
    }
    paintRange(qbEls.bw);
    const m = MODELS[qbEls.model.value];
    const q = QUANTS[qbEls.quant.value];
    const kv = KV_MODES[qbEls.kv.value];
    const nCtx = +qbEls.ctx.value;
    const bwGiBs = +qbEls.bw.value;

    $('qbBwOut').textContent = `${bwGiBs} GiB/s`;

    // Memory breakdown (MiB)
    const pureWeightMib = (m.params * q.pureBits / 8) / MiB;
    const headerMib     = (m.params * (q.totalBpw - q.pureBits) / 8) / MiB;
    const totalWeightMib = pureWeightMib + headerMib;
    const kvBytesPerTok = 2 * m.layers * m.kvHeads * m.headDim * kv.bytes;
    const kvCapMib      = (kvBytesPerTok * nCtx) / MiB;
    const totalMemMib   = totalWeightMib + kvCapMib + HOST_MIB;

    $('qbTotalMem').textContent = `合计 ${fmtMib(totalMemMib)}`;
    $('qbLgW').textContent  = fmtMib(pureWeightMib);
    $('qbLgH').textContent  = fmtMib(headerMib);
    $('qbLgKv').textContent = fmtMib(kvCapMib);

    $('qbSegW').style.width  = ((pureWeightMib / totalMemMib) * 100).toFixed(2) + '%';
    $('qbSegH').style.width  = ((headerMib / totalMemMib) * 100).toFixed(2) + '%';
    $('qbSegKv').style.width = ((kvCapMib / totalMemMib) * 100).toFixed(2) + '%';
    $('qbSegO').style.width  = ((HOST_MIB / totalMemMib) * 100).toFixed(2) + '%';

    // RAM verdict
    let ramCls = 'ok';
    let ramMsg = `8 GB 主流手机安全余量可控（预估总占 ${fmtMib(totalMemMib)}，落在 2.7 GiB 稳态甜点内）`;
    if (totalMemMib > 3200) {
      ramCls = 'bad';
      ramMsg = totalMemMib <= 5400
        ? `8 GB 手机超载高危（${fmtMib(totalMemMib)} > 3.2 GiB 红线，极易触发 LMK）；需 12 GB+ 旗舰机承载`
        : `连 12 GB 手机也会触发 LMK 强杀（${fmtMib(totalMemMib)}）——这正是原版浮点塞不进手机的铁证`;
    } else if (totalMemMib > 2750) {
      ramCls = 'warn';
      ramMsg = `8 GB 手机水位偏紧（${fmtMib(totalMemMib)}）：长 Prefill 或切后台风险高，可优先把 KV 压到 q8_0 或收紧上下文`;
    }
    const ramEl = $('qbRamStatus');
    ramEl.className = 'qb-ram-status ' + ramCls;
    ramEl.textContent = ramMsg;

    // Decode latency tug-of-war (assume mid-conversation 50% context filled for active KV read)
    const activeKvMib = kvCapMib * 0.5;
    const readGib = (totalWeightMib + activeKvMib) / 1024;
    const bwMs = (readGib / bwGiBs) * 1000;
    const dqMs = (m.params / 1e9) * q.dqMsPerB + kv.dqExtraMs * (nCtx / 4096);
    const totalMs = bwMs + dqMs;
    const estTokS = 1000 / totalMs;

    $('qbTokS').textContent = `估 ≈ ${estTokS.toFixed(1)} tok/s（${totalMs.toFixed(1)} ms/字）`;
    $('qbBwMs').textContent = `${bwMs.toFixed(1)} ms`;
    $('qbDqMs').textContent = `${dqMs.toFixed(1)} ms`;
    $('qbPrefill').textContent = q.prefill;

    const dqShare = (dqMs / totalMs) * 100;
    $('qbTugBw').style.width = (100 - dqShare).toFixed(1) + '%';
    $('qbTugDq').style.width = dqShare.toFixed(1) + '%';

    const diagCls = q.risk === 'bad' ? 'bad' : (q.risk === 'warn' || kv.risk === 'warn' || dqShare > 35) ? 'warn' : 'ok';
    const dqWarning = dqShare >= 35
      ? `解包开销占比高达 ${dqShare.toFixed(0)}%，已吃掉低位宽省下的带宽红利！`
      : `内存搬运占主导（${(100 - dqShare).toFixed(0)}%），解包负担轻。`;
    const diagEl = $('qbDiag');
    diagEl.className = 'qb-diag ' + diagCls;
    diagEl.textContent = `${dqWarning} 权重：${q.qMsg}；KV：${kv.msg}。`;
  }

  function applyQbPreset(key) {
    const p = QB_PRESETS[key];
    qbEls.model.value = p.model;
    qbEls.quant.value = p.quant;
    qbEls.kv.value    = p.kv;
    qbEls.ctx.value   = String(p.ctx);
    qbEls.bw.value    = String(p.bw);
    updateBench(key);
  }

  all('.qb-pbtn').forEach(b => { b.onclick = () => applyQbPreset(b.dataset.qbpreset); });
  Object.values(qbEls).forEach(el => { el.oninput = () => updateBench(null); });
  $('qbReset').onclick = () => applyQbPreset('sweet');
  applyQbPreset('sweet');
})();
