(function initEdgeAi004Widgets() {
  /* ========================================================================
     1. Sampling Lab (Temperature + Top-K / Top-P / Min-P + Roulette Draw)
     Strictly matches Section 1 prose & Self-check Q1.
     ======================================================================== */
  const slRoot = $('widget-sampling-lab');
  if (slRoot) {
    const PRESETS = {
      normal: {
        label: '常规续写：海边吹来一阵___',
        items: [
          { word: '微风', logit: 4.0, noise: false },
          { word: '海风', logit: 3.5, noise: false },
          { word: '清风', logit: 2.5, noise: false },
          { word: '大风', logit: 1.5, noise: false },
          { word: '海浪', logit: 0.5, noise: true },
          { word: '汽车', logit: -1.0, noise: true }
        ]
      },
      peak: {
        label: '极度自信尖峰：中国的首都是___',
        items: [
          { word: '北京', logit: 5.55, noise: false },
          { word: '上海', logit: 1.0, noise: true },
          { word: '南京', logit: 1.0, noise: true },
          { word: '北方', logit: 1.0, noise: true },
          { word: '海边', logit: 1.0, noise: true },
          { word: '汽车', logit: 1.0, noise: true }
        ]
      }
    };

    const FILTER_META = {
      none: { name: '未截断', lbl: '截断参数（未启用）', min: 1, max: 6, step: 1, val: 3 },
      topk: { name: 'Top-K', lbl: 'Top-K 保留名额 K', min: 1, max: 6, step: 1, val: 4 },
      topp: { name: 'Top-P', lbl: 'Top-P 累计概率 P', min: 0.50, max: 0.99, step: 0.05, val: 0.90 },
      minp: { name: 'Min-P', lbl: 'Min-P 相对门槛系数', min: 0.02, max: 0.40, step: 0.02, val: 0.10 }
    };

    let presetKey = 'normal';
    let filterKey = 'none';
    let temp = 1.0;
    let paramVals = { topk: 4, topp: 0.90, minp: 0.10 };
    let lastPicked = -1;
    let drawCounts = [0, 0, 0, 0, 0, 0];
    let totalDraws = 0;

    const pillEl = $('slPill');
    const tempInput = $('slTemp');
    const tempValEl = $('slTempVal');
    const paramInput = $('slParam');
    const paramLblEl = $('slParamLbl');
    const paramValEl = $('slParamVal');
    const threshInfoEl = $('slThreshInfo');
    const barsEl = $('slBars');
    const drawResEl = $('slDrawRes');
    const statKeptEl = $('slStatKept');
    const statNoiseEl = $('slStatNoise');
    const noiseBoxEl = $('slNoiseBox');
    const statTop1El = $('slStatTop1');
    const noteEl = $('slNote');

    function softmax(logits, T) {
      if (T <= 0.001) {
        const mx = Math.max(...logits);
        return logits.map((x, idx) => (x === mx && logits.indexOf(mx) === idx ? 1 : 0));
      }
      const scaled = logits.map(x => x / T);
      const mx = Math.max(...scaled);
      const exps = scaled.map(x => Math.exp(x - mx));
      const sum = exps.reduce((a, b) => a + b, 0);
      return exps.map(e => e / sum);
    }

    function computeDist() {
      const items = PRESETS[presetKey].items;
      const rawProbs = softmax(items.map(it => it.logit), temp);
      let kept = items.map(() => true);
      let threshText = '无截断：全部 6 词均保留在抽签箱中';

      if (temp <= 0.001) {
        kept = rawProbs.map(p => p > 0.5);
        threshText = 'T = 0 贪心解码：直接锁定最高分第 1 名（100% 确定）';
      } else if (filterKey === 'topk') {
        const k = Math.round(paramVals.topk);
        kept = items.map((_, i) => i < k);
        threshText = `Top-K (K=${k})：硬切保留前 ${k} 名，第 ${k + 1} 名起全部清零`;
      } else if (filterKey === 'topp') {
        const pCut = paramVals.topp;
        let cum = 0;
        kept = rawProbs.map((p, i) => {
          const keep = i === 0 || cum < pCut - 1e-9;
          cum += p;
          return keep;
        });
        const cnt = kept.filter(Boolean).length;
        threshText = `Top-P (P=${pCut.toFixed(2)})：从左累加达 ${(pCut * 100).toFixed(0)}% 落刀，留 ${cnt} 词`;
      } else if (filterKey === 'minp') {
        const mp = paramVals.minp;
        const pMax = Math.max(...rawProbs);
        const absCut = mp * pMax;
        kept = rawProbs.map((p, i) => i === 0 || p >= absCut - 1e-9);
        threshText = `Min-P (${mp.toFixed(2)})：门槛线 = ${(mp * 100).toFixed(0)}% × ${(pMax * 100).toFixed(1)}% = ${(absCut * 100).toFixed(1)}%`;
      }

      const keptSum = rawProbs.reduce((acc, p, i) => acc + (kept[i] ? p : 0), 0) || 1;
      const finalProbs = rawProbs.map((p, i) => (kept[i] ? p / keptSum : 0));
      return { items, rawProbs, kept, finalProbs, threshText };
    }

    function syncParamSlider() {
      const m = FILTER_META[filterKey];
      paramLblEl.textContent = m.lbl;
      if (filterKey === 'none') {
        paramInput.disabled = true;
        paramValEl.textContent = '—';
      } else {
        paramInput.disabled = false;
        paramInput.min = String(m.min);
        paramInput.max = String(m.max);
        paramInput.step = String(m.step);
        paramInput.value = String(paramVals[filterKey]);
        paramValEl.textContent = filterKey === 'topk'
          ? `K = ${Math.round(paramVals.topk)}`
          : paramVals[filterKey].toFixed(2);
      }
      if (typeof paintRange === 'function') {
        paintRange(tempInput);
        paintRange(paramInput);
      }
    }

    function renderSl() {
      const { items, rawProbs, kept, finalProbs, threshText } = computeDist();
      const fmtP = p => `${(p * 100).toFixed(1)}%`;

      tempValEl.textContent = temp <= 0.001 ? '0.0（贪心）' : temp.toFixed(1);
      const filterTag = temp <= 0.001
        ? '贪心锁定'
        : (filterKey === 'none'
          ? '未截断'
          : (filterKey === 'topk' ? `Top-K=${Math.round(paramVals.topk)}` : `${FILTER_META[filterKey].name}=${paramVals[filterKey].toFixed(2)}`));
      pillEl.textContent = `T = ${temp.toFixed(1)} · ${filterTag}`;
      threshInfoEl.textContent = threshText;

      barsEl.innerHTML = '';
      items.forEach((it, i) => {
        const isKept = kept[i];
        const row = document.createElement('div');
        row.className = 'sl-item';
        if (!isKept) row.classList.add('is-cut');
        else if (it.noise) row.classList.add('is-noise-kept');
        if (i === lastPicked) row.classList.add('is-picked');

        const barW = (isKept ? finalProbs[i] * 100 : rawProbs[i] * 100).toFixed(1);
        const cntBadge = totalDraws > 0 && drawCounts[i] > 0 ? `<span class="sl-cnt">${drawCounts[i]}次</span>` : '';
        const pctHtml = isKept
          ? `<span class="sl-raw">${fmtP(rawProbs[i])}→</span><span>${fmtP(finalProbs[i])}</span>${cntBadge}`
          : `<span class="sl-raw">${fmtP(rawProbs[i])}</span><span class="sl-tag-cut">已斩</span>`;

        row.innerHTML =
          `<div class="sl-word ${it.noise ? 'is-noise' : ''}"><span>${it.word}</span><small>${it.logit.toFixed(1)}</small></div>` +
          `<div class="sl-track"><div class="sl-bar-fill" style="width:${barW}%"></div></div>` +
          `<div class="sl-pct">${pctHtml}</div>`;
        barsEl.appendChild(row);
      });

      const keptCnt = kept.filter(Boolean).length;
      const noiseProb = finalProbs.reduce((acc, p, i) => acc + (items[i].noise ? p : 0), 0);
      statKeptEl.textContent = `${keptCnt} / 6 个`;
      statNoiseEl.textContent = fmtP(noiseProb);
      noiseBoxEl.className = 'sl-metric ' + (noiseProb > 0.05 ? 'is-warn' : (noiseProb < 0.001 ? 'is-safe' : ''));
      statTop1El.textContent = `${items[0].word} ${fmtP(finalProbs[0])}`;

      // Contextual teaching note
      if (temp <= 0.001) {
        noteEl.textContent = 'T = 0 退化为贪心解码：直接锁定分数最高的第 1 名，100% 确定可复现，适合信息提取和结构化输出，但开放写作易显得呆板或复读。';
      } else if (presetKey === 'peak' && temp >= 1.5) {
        if (filterKey === 'minp' && noiseProb < 0.001) {
          noteEl.textContent = '亮点命中！在高温 T ≥ 1.5 的极度自信尖峰下，Min-P 按最高词比例动态抬高门槛线，干净斩光所有错误词、守住 100% 精准。';
        } else if (filterKey === 'topp' && noiseProb > 0.05) {
          noteEl.textContent = `看清楚 Top-P 的软肋：高温把“北京”拍低后，为了凑够 ${(paramVals.topp * 100).toFixed(0)}% 面积，Top-P 被迫拖进了错误词（出错率 ${fmtP(noiseProb)}）！切到 Min-P 试试对比。`;
        } else if (filterKey === 'topk' && noiseProb > 0.05) {
          noteEl.textContent = `Top-K 机械保留前 ${Math.round(paramVals.topk)} 名，把错误词硬放进抽签箱（出错率 ${fmtP(noiseProb)}）。切到 Min-P 观察区别。`;
        } else {
          noteEl.textContent = `高温拍平了原本悬殊的分差，错误词合计拿到 ${fmtP(noiseProb)} 抽中概率——这也是温度开太高时模型容易答错事实题的原因。`;
        }
      } else if (presetKey === 'peak' && filterKey === 'topk' && Math.round(paramVals.topk) > 1) {
        noteEl.textContent = `典型 Top-K 翻车现场：“北京”原始概率已高达 ${fmtP(rawProbs[0])}，固定 K=${Math.round(paramVals.topk)} 仍强行塞进 ${Math.round(paramVals.topk) - 1} 个错误词；切到 Top-P 或 Min-P 可立刻锁死。`;
      } else if (temp > 1.3 && filterKey === 'none') {
        noteEl.textContent = `高温把长尾噪音词（海浪、汽车）抬高到了合计 ${fmtP(noiseProb)}——长对话连续抽签几十次很容易踩雷；试试切到 Min-P 剪掉尾巴！`;
      } else {
        noteEl.textContent = `当前由 ${keptCnt} 个保留词按重归一化后的百分比组成转盘，离谱/错误词合计占比 ${fmtP(noiseProb)}。点击“模拟抽签”亲手看随机落点。`;
      }
    }

    function drawOnce(finalProbs) {
      const r = Math.random();
      let acc = 0;
      for (let i = 0; i < finalProbs.length; i++) {
        acc += finalProbs[i];
        if (r <= acc) return i;
      }
      return finalProbs.findIndex(p => p > 0);
    }

    function resetDraws() {
      lastPicked = -1;
      drawCounts = [0, 0, 0, 0, 0, 0];
      totalDraws = 0;
      drawResEl.textContent = '点击左侧按钮模拟按当前转盘概率抽签';
    }

    all('[data-preset]', slRoot).forEach(btn => {
      btn.onclick = () => {
        presetKey = btn.dataset.preset;
        all('[data-preset]', slRoot).forEach(b => b.setAttribute('aria-pressed', String(b.dataset.preset === presetKey)));
        resetDraws();
        renderSl();
      };
    });
    all('[data-filter]', slRoot).forEach(btn => {
      btn.onclick = () => {
        filterKey = btn.dataset.filter;
        all('[data-filter]', slRoot).forEach(b => b.setAttribute('aria-pressed', String(b.dataset.filter === filterKey)));
        resetDraws();
        syncParamSlider();
        renderSl();
      };
    });

    tempInput.oninput = () => {
      temp = Number(tempInput.value);
      if (typeof paintRange === 'function') paintRange(tempInput);
      resetDraws();
      renderSl();
    };
    paramInput.oninput = () => {
      if (filterKey === 'none') return;
      paramVals[filterKey] = Number(paramInput.value);
      syncParamSlider();
      resetDraws();
      renderSl();
    };

    $('slDraw1').onclick = () => {
      const { items, finalProbs } = computeDist();
      const idx = drawOnce(finalProbs);
      lastPicked = idx;
      drawCounts[idx] += 1;
      totalDraws += 1;
      const it = items[idx];
      drawResEl.innerHTML = `本次抽中：<b class="${it.noise ? 'is-bad' : ''}">${it.word}</b>${it.noise ? '（踩中噪音/错词！）' : '（合理候选）'} · 累计 ${totalDraws} 次`;
      renderSl();
    };
    $('slDraw20').onclick = () => {
      const { items, finalProbs } = computeDist();
      let noiseHits = 0;
      let last = 0;
      for (let t = 0; t < 20; t++) {
        const idx = drawOnce(finalProbs);
        drawCounts[idx] += 1;
        totalDraws += 1;
        if (items[idx].noise) noiseHits += 1;
        last = idx;
      }
      lastPicked = last;
      drawResEl.innerHTML = `连抽 20 次完成（累计 ${totalDraws} 次）：本次踩中噪音/错词 <b class="${noiseHits > 0 ? 'is-bad' : ''}">${noiseHits} 次</b>`;
      renderSl();
    };
    $('slDrawClear').onclick = () => { resetDraws(); renderSl(); };

    syncParamSlider();
    renderSl();
  }

  /* ========================================================================
     2. Prefill vs Decode Roofline Bottleneck Bench
     Strictly matches Section 3.1-3.2 prose formulas.
     ======================================================================== */
  const pdRoot = $('widget-prefill-decode-bench');
  if (pdRoot) {
    const SCENES = {
      base: { L: 64, size: 2.0, bw: 40, comp: 600 },
      long: { L: 1024, size: 2.0, bw: 40, comp: 600 },
      big:  { L: 64, size: 4.0, bw: 40, comp: 600 },
      old:  { L: 64, size: 2.0, bw: 20, comp: 600 }
    };

    let state = { ...SCENES.base };

    const inLen = $('pdLen');
    const inSize = $('pdSize');
    const inBw = $('pdBw');
    const inComp = $('pdComp');

    const valLen = $('pdLenVal');
    const valSize = $('pdSizeVal');
    const valBw = $('pdBwVal');
    const valComp = $('pdCompVal');

    const pillEl = $('pdPill');
    const preTagEl = $('pdPreTag');
    const ttftEl = $('pdTtft');
    const preMemTxt = $('pdPreMemTxt');
    const preCmpTxt = $('pdPreCmpTxt');
    const preMemBar = $('pdPreMemBar');
    const preCmpBar = $('pdPreCmpBar');

    const decTagEl = $('pdDecTag');
    const tpsEl = $('pdTps');
    const decSubEl = $('pdDecSub');
    const decMemTxt = $('pdDecMemTxt');
    const decCmpTxt = $('pdDecCmpTxt');
    const decMemBar = $('pdDecMemBar');
    const decCmpBar = $('pdDecCmpBar');
    const noteEl = $('pdNote');

    function fmtMs(ms) {
      return ms >= 1000 ? `${(ms / 1000).toFixed(2)} s` : `${Math.round(ms)} ms`;
    }

    function syncInputs() {
      inLen.value = String(state.L);
      inSize.value = String(state.size);
      inBw.value = String(state.bw);
      inComp.value = String(state.comp);
      if (typeof paintRange === 'function') {
        [inLen, inSize, inBw, inComp].forEach(paintRange);
      }
    }

    function renderPd() {
      const paramsB = state.size * 1.5; // 2.0 GB 4-bit ~ 3.0B params
      const flopsPerTok = 2.0 * paramsB; // GFLOPs per token

      const preMemMs = (state.size / state.bw) * 1000;
      const preCmpMs = (state.L * flopsPerTok / state.comp) * 1000;
      const preTotMs = Math.max(preMemMs, preCmpMs);
      const preComputeBound = preCmpMs >= preMemMs;

      const decMemMs = (state.size / state.bw) * 1000;
      const decCmpMs = (1.0 * flopsPerTok / state.comp) * 1000;
      const decTotMs = Math.max(decMemMs, decCmpMs);
      const decMemBound = decMemMs >= decCmpMs;
      const tps = 1000 / decTotMs;
      const idlePct = decMemBound ? Math.max(0, (1 - decCmpMs / decMemMs) * 100) : 0;

      valLen.textContent = `${state.L.toLocaleString()} Token`;
      valSize.textContent = `${state.size.toFixed(1)} GB（~${paramsB.toFixed(1)}B）`;
      valBw.textContent = `${state.bw} GB/s`;
      valComp.textContent = `${state.comp} GFLOP/s`;

      // Prefill card
      preTagEl.textContent = preComputeBound ? '算力密集' : '带宽密集';
      preTagEl.className = 'pd-tag' + (preComputeBound ? '' : ' is-warm');
      ttftEl.textContent = fmtMs(preTotMs);
      preMemTxt.textContent = fmtMs(preMemMs);
      preCmpTxt.textContent = fmtMs(preCmpMs);
      const preMax = Math.max(preMemMs, preCmpMs, 1);
      preMemBar.style.width = `${Math.max(4, (preMemMs / preMax) * 100).toFixed(1)}%`;
      preCmpBar.style.width = `${Math.max(4, (preCmpMs / preMax) * 100).toFixed(1)}%`;

      // Decode card
      decTagEl.textContent = decMemBound ? '带宽密集' : '算力密集';
      decTagEl.className = 'pd-tag' + (decMemBound ? ' is-warm' : '');
      tpsEl.textContent = `${tps.toFixed(1)} tok/s`;
      decSubEl.textContent = decMemBound
        ? `单步约 ${fmtMs(decTotMs)} · 芯片算力空等约 ${idlePct.toFixed(0)}%`
        : `单步约 ${fmtMs(decTotMs)} · 罕见受限于极低算力`;
      decMemTxt.textContent = fmtMs(decMemMs);
      decCmpTxt.textContent = fmtMs(decCmpMs);
      const decMax = Math.max(decMemMs, decCmpMs, 1);
      decMemBar.style.width = `${Math.max(4, (decMemMs / decMax) * 100).toFixed(1)}%`;
      decCmpBar.style.width = `${Math.max(4, (decCmpMs / decMax) * 100).toFixed(1)}%`;

      pillEl.textContent = (preComputeBound && decMemBound)
        ? 'Prefill 卡算力 · Decode 卡带宽'
        : (!preComputeBound ? '极短输入：两段均受搬运影响' : '算力极低：两段均受算力限制');

      if (state.L >= 512) {
        noteEl.textContent = `长输入效果立现：输入拉长到 ${state.L} Token 后，Prefill 计算飙至 ${fmtMs(preCmpMs)}（首字明显变慢），但 Decode 每步仍只搬 ${state.size.toFixed(1)} GB 权重算 1 字，理论吐字上限纹丝不动维持 ${tps.toFixed(1)} tok/s！`;
      } else if (state.size >= 3.5) {
        noteEl.textContent = `权重膨胀到 ${state.size.toFixed(1)} GB 后，每吐 1 字要从内存搬运的数据量成倍增加，Decode 理论上限直接跌到 ${tps.toFixed(1)} tok/s——这就是手机端偏爱小参数 + 4 位量化的根本物理原因。`;
      } else if (state.bw <= 25) {
        noteEl.textContent = `老旧低带宽手机（${state.bw} GB/s）：虽然 Prefill 依然主要卡在算力（${fmtMs(preTotMs)}），但 Decode 搬运耗时翻倍至 ${fmtMs(decMemMs)}，吐字天花板被硬压到 ${tps.toFixed(1)} tok/s。`;
      } else if (state.comp >= 1200) {
        noteEl.textContent = `看清楚算力天花板陷阱：把芯片算力拉到 ${state.comp} GFLOP/s 后，Prefill 首字耗时骤降到 ${fmtMs(preTotMs)}，但 Decode 依然卡死在 ${tps.toFixed(1)} tok/s（算力空等 ${idlePct.toFixed(0)}%）——内存车道不加宽，再强算力也白搭！`;
      } else {
        noteEl.textContent = `基准对照：Prefill 搬 1 趟权重（${fmtMs(preMemMs)}）供 ${state.L} 词并行算（${fmtMs(preCmpMs)}）；Decode 每吐 1 字重搬 ${state.size.toFixed(1)} GB（${fmtMs(decMemMs)}），算力 ${fmtMs(decCmpMs)} 算完后 ${idlePct.toFixed(0)}% 时间干等搬运。`;
      }
    }

    function clearPresetHighlight() {
      all('[data-scene]', pdRoot).forEach(b => b.setAttribute('aria-pressed', 'false'));
    }

    all('[data-scene]', pdRoot).forEach(btn => {
      btn.onclick = () => {
        const key = btn.dataset.scene;
        state = { ...SCENES[key] };
        all('[data-scene]', pdRoot).forEach(b => b.setAttribute('aria-pressed', String(b.dataset.scene === key)));
        syncInputs();
        renderPd();
      };
    });

    [
      [inLen, 'L'],
      [inSize, 'size'],
      [inBw, 'bw'],
      [inComp, 'comp']
    ].forEach(([el, prop]) => {
      el.oninput = () => {
        state[prop] = Number(el.value);
        clearPresetHighlight();
        if (typeof paintRange === 'function') paintRange(el);
        renderPd();
      };
    });

    syncInputs();
    renderPd();
  }
})();
