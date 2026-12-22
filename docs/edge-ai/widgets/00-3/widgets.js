(function initEdgeAi003Widgets() {
  /* ========================================================================
     1. 3-Position × 1-Head Causal Attention Stepper & Counterfactual Lab
     Data strictly matches Section 2 prose: tokens = ["买", "苹果", "手机"]
     ======================================================================== */
  const atRoot = $('widget-attention-stepper');
  if (atRoot) {
    const TOKENS = ['买', '苹果', '手机'];
    const Q = [
      [1, 0],
      [1, 1],
      [2, 0]
    ];
    const K = [
      [2, 0],
      [1, -1],
      [2, 2]
    ];
    const V_MODES = {
      base: {
        label: '基准原例',
        modIdx: -1,
        V: [[4, 0], [0, 2], [2, 6]]
      },
      cf_v0: {
        label: '反事实 A（可见 V[0] 改为 [8, 4]）',
        modIdx: 0,
        V: [[8, 4], [0, 2], [2, 6]]
      },
      cf_v2: {
        label: '反事实 B（未来 V[2] 翻 10 倍为 [20, 60]）',
        modIdx: 2,
        V: [[4, 0], [0, 2], [20, 60]]
      }
    };

    const SQRT2 = Math.SQRT2;
    const STEP_NAMES = [
      '第 1 步 · 读入 Q / K / V',
      '第 2 步 · 点积并除以 √2',
      '第 3 步 · 施加因果遮罩',
      '第 4 步 · Softmax 算权重',
      '第 5 步 · 加权混合 V 输出 O'
    ];

    function computeRow(rowIdx, V) {
      const q = Q[rowIdx];
      const raw = K.map(k => q[0] * k[0] + q[1] * k[1]);
      const scaled = raw.map(r => r / SQRT2);
      const masked = scaled.map((s, j) => (j <= rowIdx ? s : null));
      const exps = masked.map(m => (m === null ? 0 : Math.exp(m)));
      const denom = exps.reduce((a, b) => a + b, 0);
      const weights = exps.map(e => e / denom);
      const out = [0, 1].map(d =>
        weights.reduce((acc, w, j) => acc + w * V[j][d], 0)
      );
      return { raw, scaled, masked, exps, denom, weights, out };
    }

    const fmt2 = v => v.toFixed(2);
    const fmtPct = v => `${(v * 100).toFixed(1)}%`;
    const fmtVec = v => `[${v[0]}, ${v[1]}]`;
    const fmtOut = v => `[${v[0].toFixed(2)}, ${v[1].toFixed(2)}]`;
    const fmtSigned = n => (n < 0 ? `(${n})` : String(n));

    let cfKey = 'base';
    let rowIdx = 1; // Default: Pos 1 ("苹果"), hand-calculated in prose
    let step = 1;   // 1..5
    let timer = null;

    const phaseEl = $('atPhase');
    const qkvBody = $('atQkvBody');
    const pipeTitle = $('atPipeTitle');
    const slotsEl = $('atSlots');
    const formulaEl = $('atFormula');
    const statVis = $('atStatVis');
    const statWeight = $('atStatWeight');
    const statOut = $('atStatOut');
    const weightBox = $('atWeightBox');
    const outBox = $('atOutBox');
    const noteEl = $('atNote');

    const btnReset = atRoot.querySelector('[data-reset]');
    const btnPrev = atRoot.querySelector('[data-prev]');
    const btnPlay = atRoot.querySelector('[data-play]');
    const btnNext = atRoot.querySelector('[data-next]');
    const slider = atRoot.querySelector('[data-step-range]');
    const stepNo = atRoot.querySelector('[data-step-no]');
    const speedSel = atRoot.querySelector('[data-speed]');

    btnReset.innerHTML = icon('reset');
    btnPrev.innerHTML = icon('prev');
    btnPlay.innerHTML = icon('play');
    btnNext.innerHTML = icon('next');

    function pause() {
      if (timer) { clearInterval(timer); timer = null; }
      btnPlay.innerHTML = icon('play');
      btnPlay.setAttribute('aria-label', '自动播放');
    }
    if (typeof registerPause === 'function') registerPause(pause);

    function renderAt() {
      const mode = V_MODES[cfKey];
      const baseRes = computeRow(rowIdx, V_MODES.base.V);
      const curRes = computeRow(rowIdx, mode.V);

      phaseEl.textContent = STEP_NAMES[step - 1];
      pipeTitle.textContent = `Pos ${rowIdx}（${TOKENS[rowIdx]}）对全部 3 个位置的逐格追踪`;

      // 1. Render Q / K / V Table
      qkvBody.innerHTML = '';
      for (let i = 0; i < 3; i++) {
        const tr = document.createElement('tr');
        if (i === rowIdx) tr.className = 'is-row-focus';
        const isFuture = i > rowIdx;
        const isModV = i === mode.modIdx;

        const qCls = i === rowIdx ? 'cell-q-hit' : 'cell-dim';
        const kCls = step === 2 ? 'cell-k-hit' : (step >= 3 && isFuture ? 'cell-dim' : (step === 1 ? '' : 'cell-k-hit'));
        let vCls = '';
        if (isModV) vCls = 'cell-v-mod';
        else if (step === 5 && !isFuture) vCls = 'cell-v-hit';
        else if (step === 5 && isFuture) vCls = 'cell-dim';

        tr.innerHTML =
          `<td>Pos ${i}（${TOKENS[i]}）</td>` +
          `<td class="${qCls}">${fmtVec(Q[i])}</td>` +
          `<td class="${kCls}">${fmtVec(K[i])}</td>` +
          `<td class="${vCls}">${fmtVec(mode.V[i])}</td>`;

        tr.onclick = () => {
          pause();
          rowIdx = i;
          all('[data-row]', atRoot).forEach(b => b.setAttribute('aria-pressed', String(Number(b.dataset.row) === rowIdx)));
          renderAt();
        };
        qkvBody.appendChild(tr);
      }

      // 2. Render 3 Position Pipeline Slots
      slotsEl.innerHTML = '';
      for (let j = 0; j < 3; j++) {
        const isMasked = j > rowIdx;
        const slot = document.createElement('div');
        slot.className = 'at-slot';
        if (step >= 3 && isMasked) slot.classList.add('is-masked');
        else if (step >= 2 && !isMasked) slot.classList.add('is-visible-active');

        const tagCls = step >= 3 ? (isMasked ? 'blk' : 'ok') : '';
        const tagTxt = step < 3 ? (isMasked ? '未来位置' : '历史/自身') : (isMasked ? '已封死' : '可见');

        const rawTxt = step >= 2 ? `${curRes.raw[j]} → ${fmt2(curRes.scaled[j])}` : '待算';
        const maskTxt = step >= 3 ? (isMasked ? '-∞' : fmt2(curRes.scaled[j])) : '待算';
        const wTxt = step >= 4 ? fmtPct(curRes.weights[j]) : '待算';
        const wBarW = step >= 4 ? (curRes.weights[j] * 100).toFixed(1) : '0';
        const contribTxt = step >= 5
          ? (isMasked ? '[0.00, 0.00]' : fmtOut([curRes.weights[j] * mode.V[j][0], curRes.weights[j] * mode.V[j][1]]))
          : '待算';

        slot.innerHTML =
          `<div class="at-slot-h"><span>Pos ${j} ${TOKENS[j]}</span><span class="at-slot-tag ${tagCls}">${tagTxt}</span></div>` +
          `<div class="at-kv-line ${step < 2 ? 'is-pending' : (step === 2 ? 'is-hl' : '')}"><span>点积/√2</span><b>${rawTxt}</b></div>` +
          `<div class="at-kv-line ${step < 3 ? 'is-pending' : (step === 3 ? (isMasked ? 'is-blk' : 'is-hl') : (isMasked ? 'is-blk' : ''))}"><span>遮罩后</span><b>${maskTxt}</b></div>` +
          `<div class="at-kv-line ${step < 4 ? 'is-pending' : (step === 4 ? (isMasked ? 'is-blk' : 'is-hl') : '')}"><span>权重 A</span><b>${wTxt}</b></div>` +
          `<div class="at-wbar"><div class="at-wbar-fill" style="width:${wBarW}%"></div></div>` +
          `<div class="at-kv-line ${step < 5 ? 'is-pending' : (isMasked ? 'is-blk' : 'is-hl')}"><span>A×V 贡献</span><b>${contribTxt}</b></div>`;
        slotsEl.appendChild(slot);
      }

      // 3. Formula bar
      const q = Q[rowIdx];
      if (step === 1) {
        formulaEl.innerHTML =
          `<div>当前主角：<span class="c-q">Q[${rowIdx}] = ${fmtVec(q)}</span>（${TOKENS[rowIdx]}），准备依次核对 <span class="c-k">K[0..2]</span> 并在最后融合 <span class="c-v">V[0..2]</span></div>` +
          `<small>提示：点击下方“下一步”逐步推进，或直接点击顶部反事实按钮对比改 V 后的变化。</small>`;
      } else if (step === 2) {
        const parts = [0, 1, 2].map(j =>
          `Pos ${j}: ${q[0]}×${fmtSigned(K[j][0])}+${q[1]}×${fmtSigned(K[j][1])}=${curRes.raw[j]} (÷√2≈${fmt2(curRes.scaled[j])})`
        ).join(' ｜ ');
        formulaEl.innerHTML =
          `<div>原始点积与缩放：<span class="c-k">${parts}</span></div>` +
          `<small>${rowIdx === 1 ? '注意！Pos 2（手机）的原始匹配分 4（缩放 2.83）是全场最高分——看看下一步因果遮罩对它做什么！' : '除以 √d_k（√2≈1.414）是为了把高维点积的分数温差压回温和区间。'}</small>`;
      } else if (step === 3) {
        const maskedArr = curRes.masked.map(m => (m === null ? '<span class="c-bad">-∞</span>' : fmt2(m))).join(', ');
        formulaEl.innerHTML =
          `<div>施加因果遮罩（j &gt; ${rowIdx} 填 -∞）：[ ${maskedArr} ]</div>` +
          `<small>${rowIdx === 2 ? 'Pos 2 已是最后一个词，前面全部 3 个位置都在历史/当前范围内，没有未来词需要封锁。' : `所有排在 Pos ${rowIdx} 右侧的未来位置被一刀覆写为 -∞，彻底阻断偷看未来。`}</small>`;
      } else if (step === 4) {
        const expParts = [0, 1, 2].map(j =>
          curRes.masked[j] === null ? 'e^(-∞)=0' : `e^(${fmt2(curRes.masked[j])})≈${fmt2(curRes.exps[j])}`
        ).join('，');
        formulaEl.innerHTML =
          `<div>Softmax：${expParts}（分母≈${fmt2(curRes.denom)}）→ <span class="c-q">A[${rowIdx}] = [${curRes.weights.map(fmtPct).join(', ')}]</span></div>` +
          `<small>这一步完全只用到 Q、K 和因果遮罩，与 V 无关；因此无论怎么改 V，这组百分比都严格不变。</small>`;
      } else {
        const terms = [0, 1, 2].map(j =>
          `${curRes.weights[j].toFixed(3)}×${fmtVec(mode.V[j])}`
        ).join(' + ');
        formulaEl.innerHTML =
          `<div><span class="c-v">O[${rowIdx}]</span> = ${terms} = <span class="c-v">${fmtOut(curRes.out)}</span></div>` +
          `<small>未来位置乘数严格为 0.000，所以即使它对应的 V 向量剧烈变动，也无法向本行注入任何数值。</small>`;
      }

      // 4. Readouts & comparison to base
      const visText = rowIdx === 0
        ? '仅 Pos 0（遮罩 Pos 1, 2）'
        : (rowIdx === 1 ? 'Pos 0 ~ 1（遮罩 Pos 2）' : 'Pos 0 ~ 2（全可见）');
      statVis.textContent = visText;

      const wStr = curRes.weights.map(fmtPct).join(' / ');
      weightBox.className = 'at-metric';
      if (step >= 4) {
        statWeight.textContent = cfKey === 'base' ? wStr : `${wStr}（与基准严格一致）`;
        if (cfKey !== 'base') weightBox.classList.add('is-same');
      } else {
        statWeight.textContent = '步进至第 4 步揭晓';
      }

      const outChanged = Math.abs(curRes.out[0] - baseRes.out[0]) > 1e-4 || Math.abs(curRes.out[1] - baseRes.out[1]) > 1e-4;
      outBox.className = 'at-metric';
      if (step >= 5) {
        if (cfKey === 'base') {
          statOut.textContent = fmtOut(curRes.out);
          outBox.classList.add('is-same');
        } else if (outChanged) {
          statOut.textContent = `${fmtOut(curRes.out)}（基准 ${fmtOut(baseRes.out)} → 已变）`;
          outBox.classList.add('is-changed');
        } else {
          statOut.textContent = `${fmtOut(curRes.out)}（与基准差 0.00 · 纹丝不动）`;
          outBox.classList.add('is-same');
        }
      } else {
        statOut.textContent = '步进至第 5 步揭晓';
      }

      // 5. Contextual teaching note
      if (cfKey === 'cf_v0') {
        noteEl.textContent = step < 4
          ? '已开启反事实 A（可见位置 V[0] 从 [4,0] 改为 [8,4]）：先预测一下，步进到第 4 步时注意力权重 A 会变吗？第 5 步输出 O 又会怎么变？'
          : (step === 4
            ? `验证成功！尽管 V[0] 已大改，但 Pos ${rowIdx} 的权重 A 依然严格是 ${wStr}——因为 Q 和 K 没变，权重分配与 V 无关。`
            : `结果揭晓：权重 A 一位小数都没动，但因为 Pos ${rowIdx} 对 Pos 0 有 ${fmtPct(curRes.weights[0])} 权重，输出 O[${rowIdx}] 从基准 ${fmtOut(baseRes.out)} 变为 ${fmtOut(curRes.out)}！`);
      } else if (cfKey === 'cf_v2') {
        if (rowIdx < 2) {
          noteEl.textContent = step < 5
            ? `已开启反事实 B（未来位置 V[2] 狂翻 10 倍至 [20,60]）：当前站在 Pos ${rowIdx}，预测一下这 10 倍改动会影响 O[${rowIdx}] 吗？`
            : `因果遮罩铁证！Pos ${rowIdx} 对未来 Pos 2 的权重被锁死为 0.0%，哪怕 V[2] 暴涨 10 倍，O[${rowIdx}] 依然严格等于 ${fmtOut(curRes.out)}，丝毫不受污染！（点上方“Pos 2（手机）”试试对比）`;
        } else {
          noteEl.textContent = step < 5
            ? '当前切到了 Pos 2（手机）：它能合法看到自己（Pos 2），往前步进到第 5 步对比它和 Pos 1 的截然不同反应。'
            : `对比鲜明！Pos 2 自己能看见 V[2]（权重 ${fmtPct(curRes.weights[2])}），所以 O[2] 从基准 ${fmtOut(baseRes.out)} 一举飙升至 ${fmtOut(curRes.out)}——修改只影响它自身及更后面的词。`;
        }
      } else {
        const baseNotes = [
          `第 1 步：固定观察 Pos ${rowIdx}（${TOKENS[rowIdx]}）。它会拿自己的查询单 Q[${rowIdx}] 去问每个位置的索引标签 K，最后再按权重提取各位置的干货 V。`,
          `第 2 步：算出 Q[${rowIdx}] 与全部 3 个 K 的点积并除以 √2。注意此刻还没施加因果遮罩，右侧未来位置的原始分也先算出来了。`,
          rowIdx === 1
            ? '第 3 步：因果遮罩出手！尽管 Pos 2（手机）的原始分 2.83 是全场最高，但它在未来，直接被压成 -∞——站在“苹果”时绝不能偷看后面的“手机”。'
            : (rowIdx === 0
              ? '第 3 步：Pos 0（买）是整句话第 1 个词，后面的 Pos 1 和 Pos 2 全在未来，都被因果遮罩压成 -∞，所以它只能看自己。'
              : '第 3 步：Pos 2（手机）在句尾，所有词都已出现在历史或当前位置，因此 3 个分数全部保留可见。'),
          `第 4 步：Softmax 把遮罩后的分数转成总和为 100% 的权重 A[${rowIdx}] = [${wStr}]。被填 -∞ 的未来位置权重精准归零。`,
          rowIdx === 1
            ? '第 5 步完成！原本孤立的“苹果”V[1]=[0,2]，吸纳了 80.4% 来自前面“买”的特征后，输出蜕变为 [3.22, 0.39]。现在点顶部两个“反事实”按钮做验证！'
            : `第 5 步完成！Pos ${rowIdx}（${TOKENS[rowIdx]}）融合前文后的输出为 ${fmtOut(curRes.out)}。可点击左侧表格任意一行或顶部反事实按钮继续对比。`
        ];
        noteEl.textContent = baseNotes[step - 1];
      }

      // Sync playbar
      slider.value = String(step);
      if (typeof paintRange === 'function') paintRange(slider);
      stepNo.textContent = `${step} / 5`;
      btnPrev.disabled = step <= 1;
      btnNext.disabled = step >= 5;
      btnReset.disabled = step === 1;
      if (step >= 5) pause();
    }

    all('[data-cf]', atRoot).forEach(btn => {
      btn.onclick = () => {
        pause();
        cfKey = btn.dataset.cf;
        all('[data-cf]', atRoot).forEach(b => b.setAttribute('aria-pressed', String(b.dataset.cf === cfKey)));
        renderAt();
      };
    });
    all('[data-row]', atRoot).forEach(btn => {
      btn.onclick = () => {
        pause();
        rowIdx = Number(btn.dataset.row);
        all('[data-row]', atRoot).forEach(b => b.setAttribute('aria-pressed', String(Number(b.dataset.row) === rowIdx)));
        renderAt();
      };
    });

    btnReset.onclick = () => { pause(); step = 1; renderAt(); };
    btnPrev.onclick = () => { pause(); step = Math.max(1, step - 1); renderAt(); };
    btnNext.onclick = () => { pause(); step = Math.min(5, step + 1); renderAt(); };
    slider.oninput = () => { pause(); step = Number(slider.value); renderAt(); };
    btnPlay.onclick = () => {
      if (timer) { pause(); return; }
      if (step >= 5) { step = 1; renderAt(); }
      btnPlay.innerHTML = icon('pause');
      btnPlay.setAttribute('aria-label', '暂停播放');
      const rate = Number(speedSel.value) || 1;
      timer = setInterval(() => {
        step += 1;
        renderAt();
      }, Math.round(1450 / rate));
    };
    speedSel.onchange = () => {
      if (timer) { pause(); btnPlay.click(); }
    };

    renderAt();
  }

  /* ========================================================================
     2. GQA Head-Sharing Explorer (Fixed 8 Q Heads, D = 512, d_head = 64)
     ======================================================================== */
  const gqRoot = $('widget-gqa-explorer');
  if (gqRoot) {
    const H_Q = 8;
    const D_MODEL = 512;
    const D_HEAD = D_MODEL / H_Q; // 64
    const BASE_KV_ELEMS = 2 * H_Q * D_HEAD; // 1024
    const W_Q_PARAMS = D_MODEL * (H_Q * D_HEAD); // 262,144

    const CONFIGS = {
      8: {
        pill: 'MHA · 1:1 独享',
        barCls: 'is-heavy',
        note: 'MHA（多头注意力）：8 个 Q 头各配 1 组独立 K/V，表达最自由；但每 Token 需产出并留存满载 100% 的 K/V，长上下文时手机内存与读取带宽压力最大。'
      },
      4: {
        pill: 'GQA · 2:1 分组共享',
        barCls: '',
        note: 'GQA 2:1：每 2 个相邻 Q 头共享 1 组 K/V，每 Token K/V 账单直接减半（省 50%），W_K 与 W_V 参数也同步减半，表达力几乎无损。'
      },
      2: {
        pill: 'GQA · 4:1 端侧主力',
        barCls: '',
        note: 'GQA 4:1（现代 1B–8B 端侧主力）：保留全部 8 个独立提问视角，但同组 4 个 Q 头共用 1 份 K/V，直接砍掉 75% 的历史 K/V 账单，性价比最高。'
      },
      1: {
        pill: 'MQA · 8:1 全员共享',
        barCls: 'is-tiny',
        note: 'MQA（多查询注意力）：全部 8 个 Q 头挤在唯一 1 组 K/V 上，账单压缩到极限的 12.5%（省 87.5%），但不同视角共用同一份索引与内容容易损失复杂任务细节。'
      }
    };

    let kvHeads = 2;
    let activeQ = 5;

    const pillEl = $('gqPill');
    const qRowEl = $('gqQRow');
    const wiresEl = $('gqWires');
    const kvRowEl = $('gqKvRow');
    const barPctEl = $('gqBarPct');
    const fillEl = $('gqFill');
    const statMapEl = $('gqStatMap');
    const statElemsEl = $('gqStatElems');
    const statParamsEl = $('gqStatParams');
    const noteEl = $('gqNote');

    function renderGq() {
      const cfg = CONFIGS[kvHeads];
      const groupSize = H_Q / kvHeads;
      const activeKv = Math.floor(activeQ / groupSize);
      const groupStart = activeKv * groupSize;
      const groupEnd = groupStart + groupSize - 1;

      pillEl.textContent = cfg.pill;

      // Render 8 Q head buttons
      qRowEl.innerHTML = '';
      for (let q = 0; q < H_Q; q++) {
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'gq-q-btn';
        if (q === activeQ) btn.classList.add('is-active');
        else if (Math.floor(q / groupSize) === activeKv) btn.classList.add('is-peer');
        btn.textContent = `Q${q}`;
        btn.setAttribute('aria-pressed', String(q === activeQ));
        btn.onclick = () => { activeQ = q; renderGq(); };
        qRowEl.appendChild(btn);
      }

      // Render SVG Bezier wires in 680 × 78 coordinate space
      const W = 680;
      let svgHtml = '';
      for (let q = 0; q < H_Q; q++) {
        const kv = Math.floor(q / groupSize);
        const x1 = ((q + 0.5) / H_Q) * W;
        const x2 = ((kv + 0.5) / kvHeads) * W;
        let cls = 'gq-wire';
        if (q === activeQ) cls += ' is-active';
        else if (kv === activeKv) cls += ' is-peer';
        svgHtml += `<path class="${cls}" d="M ${x1.toFixed(1)} 2 C ${x1.toFixed(1)} 42, ${x2.toFixed(1)} 36, ${x2.toFixed(1)} 76"/>`;
      }
      wiresEl.innerHTML = svgHtml;

      // Render KV head boxes
      kvRowEl.style.gridTemplateColumns = `repeat(${kvHeads}, minmax(0, 1fr))`;
      kvRowEl.innerHTML = '';
      for (let kv = 0; kv < kvHeads; kv++) {
        const box = document.createElement('div');
        box.className = 'gq-kv-box' + (kv === activeKv ? ' is-hit' : '');
        const s = kv * groupSize;
        const e = s + groupSize - 1;
        const rangeTxt = groupSize === 1 ? `独享 Q${s}` : `共享 Q${s}–Q${e}`;
        box.innerHTML = `<span>KV${kv}</span><small>${rangeTxt}</small>`;
        kvRowEl.appendChild(box);
      }

      // Metrics & proportional bar
      const kvElems = 2 * kvHeads * D_HEAD;
      const pct = (kvElems / BASE_KV_ELEMS) * 100;
      const saved = 100 - pct;
      const wKvParams = 2 * D_MODEL * (kvHeads * D_HEAD);

      barPctEl.textContent = saved === 0
        ? '100%（基准满载 · 省 0%）'
        : `${pct % 1 === 0 ? pct.toFixed(0) : pct.toFixed(1)}%（省下 ${saved % 1 === 0 ? saved.toFixed(0) : saved.toFixed(1)}%）`;
      fillEl.style.width = `${pct}%`;
      fillEl.className = `gq-fill ${cfg.barCls}`.trim();

      const peerLabel = groupSize === 1 ? '独享无兄弟' : `同组 Q${groupStart}–Q${groupEnd}`;
      statMapEl.textContent = `Q${activeQ} → KV${activeKv}（${peerLabel}）`;
      statElemsEl.textContent = `${kvElems.toLocaleString()} 个（2×${kvHeads}×${D_HEAD}）`;
      statParamsEl.textContent = `${wKvParams.toLocaleString()}（W_Q 恒定 ${W_Q_PARAMS.toLocaleString()}）`;
      noteEl.textContent = cfg.note;
    }

    all('[data-kv]', gqRoot).forEach(btn => {
      btn.onclick = () => {
        kvHeads = Number(btn.dataset.kv);
        all('[data-kv]', gqRoot).forEach(b => b.setAttribute('aria-pressed', String(Number(b.dataset.kv) === kvHeads)));
        renderGq();
      };
    });

    renderGq();
  }
})();
