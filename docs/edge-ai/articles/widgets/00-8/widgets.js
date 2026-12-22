(function init008Widgets(){
  // ===== Widget 1: big.LITTLE Thread Scaling & Memory Bandwidth Ceiling =====
  const CORES = [
    { name: 'Big-0', tier: '大核', cls: 'big', pRate: 4.0, bw: 10.0 },
    { name: 'Big-1', tier: '大核', cls: 'big', pRate: 4.0, bw: 10.0 },
    { name: 'Mid-0', tier: '中核', cls: 'mid', pRate: 3.0, bw: 8.0 },
    { name: 'Mid-1', tier: '中核', cls: 'mid', pRate: 3.0, bw: 8.0 },
    { name: 'Lit-0', tier: '小核', cls: 'lit', pRate: 1.0, bw: 4.0 },
    { name: 'Lit-1', tier: '小核', cls: 'lit', pRate: 1.0, bw: 4.0 },
    { name: 'Lit-2', tier: '小核', cls: 'lit', pRate: 1.0, bw: 4.0 },
    { name: 'Lit-3', tier: '小核', cls: 'lit', pRate: 1.0, bw: 4.0 },
  ];
  const W_PREFILL = 48.0;
  const BYTES_DECODE = 120.0;
  const BW_CAP = 30.0;
  const SYNC_STEP = 0.25;
  const MAX_AXIS_MS = 12.5;
  const T1_BASE = 12.0;

  let blMode = 'prefill';
  let blThreads = 4;

  function renderBigLittle() {
    $('blModePrefill').setAttribute('aria-pressed', String(blMode === 'prefill'));
    $('blModeDecode').setAttribute('aria-pressed', String(blMode === 'decode'));
    $('blThreads').value = String(blThreads);
    $('blThreadOut').textContent = `${blThreads} 线程`;
    all('[data-bl-t]').forEach(btn => {
      btn.setAttribute('aria-pressed', String(+btn.dataset.blT === blThreads));
    });

    const active = CORES.slice(0, blThreads);
    const syncMs = (blThreads - 1) * SYNC_STEP;

    if (blMode === 'prefill') {
      const workEach = W_PREFILL / blThreads;
      const times = active.map(c => workEach / c.pRate);
      const slowest = Math.max(...times);
      const total = slowest + syncMs;
      const speedup = T1_BASE / total;
      const avgWaitPct = (times.reduce((acc, t) => acc + (slowest - t) / slowest, 0) / blThreads) * 100;
      const barrierLeft = Math.min(100, (slowest / MAX_AXIS_MS) * 100);

      $('blLanes').innerHTML = CORES.map((c, idx) => {
        const on = idx < blThreads;
        const workMs = on ? workEach / c.pRate : 0;
        const waitMs = on ? Math.max(0, slowest - workMs) : 0;
        const wPct = Math.min(100, (workMs / MAX_AXIS_MS) * 100).toFixed(1);
        const waitPct = Math.min(100 - parseFloat(wPct), (waitMs / MAX_AXIS_MS) * 100).toFixed(1);
        const valText = on
          ? (waitMs > 0.05 ? `${workMs.toFixed(1)} + 等 ${waitMs.toFixed(1)}` : `${workMs.toFixed(2)} ms`)
          : '休眠';
        return (
          `<div class="bl-lane${on ? '' : ' is-off'}">` +
            `<div class="bl-core-tag"><span class="bl-tier bl-tier-${c.cls}">${c.tier}</span><span>${c.name}</span></div>` +
            `<div class="bl-bar-track">` +
              `<div class="bl-seg-work bl-seg-${c.cls}" style="width:${wPct}%"></div>` +
              `<div class="bl-seg-wait" style="width:${waitPct}%"></div>` +
              (on ? `<div class="bl-barrier-line" style="left:${barrierLeft.toFixed(1)}%" title="ggml_barrier 同步栅栏"></div>` : '') +
            `</div>` +
            `<div class="bl-lane-val">${valText}</div>` +
          `</div>`
        );
      }).join('');

      const syncRatio = Math.min(100, (syncMs / 2.0) * 100);
      $('blBwLabel').textContent = `每层跨核同步开销（ggml_barrier，共 ${blThreads} 线程参与等待）`;
      $('blBwVal').textContent = `+${syncMs.toFixed(2)} ms`;
      const bwFill = $('blBwFill');
      bwFill.style.width = `${syncRatio.toFixed(1)}%`;
      bwFill.className = 'bl-bw-fill' + (blThreads >= 5 ? ' is-cap' : '');

      $('blTotal').textContent = `${total.toFixed(2)} ms`;
      $('blSpeedup').textContent = `${speedup.toFixed(2)}×`;
      $('blMetricLbl').textContent = '平均栅栏空等';
      $('blMetric').textContent = `${avgWaitPct.toFixed(1)}%`;

      const vEl = $('blVerdict');
      if (blThreads === 4) {
        vEl.textContent = '全局最优甜点';
        vEl.className = 'hw-ok';
        $('blNote').textContent = '4 线程刚好占满 2 大核 + 2 中核：大核 3.00 ms、中核 4.00 ms，叠 0.75 ms 同步后总计 4.75 ms（提速 2.53×），未拖入任何慢速小核。';
      } else if (blThreads < 4) {
        vEl.textContent = '性能核未吃满';
        vEl.className = 'hw-warn';
        $('blNote').textContent = `当前仅开启 ${blThreads} 颗性能核，每线程分摊 ${workEach.toFixed(1)} 单位计算量，总耗时 ${total.toFixed(2)} ms；继续加到大中核总数（4 线程）仍可获得显著提速。`;
      } else {
        vEl.textContent = blThreads === 5 ? '小核木桶崩塌！' : '比 4 线程更慢！';
        vEl.className = 'hw-bad';
        const slowerPct = ((total / 4.75 - 1) * 100).toFixed(1);
        $('blNote').textContent = `拉入 ${blThreads - 4} 颗速率仅 1 的小核后，每线程分摊 ${workEach.toFixed(2)} 单位，小核耗时高达 ${slowest.toFixed(2)} ms！4 颗大中核早早算完却被迫在红线栅栏前大面积空等，总耗时 ${total.toFixed(2)} ms，反而比 4 线程慢了 ${slowerPct}%！`;
      }
    } else {
      const rawBw = active.reduce((s, c) => s + c.bw, 0);
      const effBw = Math.min(BW_CAP, rawBw);
      const memMs = BYTES_DECODE / effBw;
      const total = memMs + syncMs;
      const speedup = T1_BASE / total;
      const saturated = rawBw >= BW_CAP;

      $('blLanes').innerHTML = CORES.map((c, idx) => {
        const on = idx < blThreads;
        const wPct = on ? Math.min(100, (memMs / MAX_AXIS_MS) * 100).toFixed(1) : '0';
        const valText = on ? `${memMs.toFixed(2)} ms` : '休眠';
        return (
          `<div class="bl-lane${on ? '' : ' is-off'}">` +
            `<div class="bl-core-tag"><span class="bl-tier bl-tier-${c.cls}">${c.tier}</span><span>${c.name}</span></div>` +
            `<div class="bl-bar-track">` +
              `<div class="bl-seg-work bl-seg-bw" style="width:${wPct}%"></div>` +
            `</div>` +
            `<div class="bl-lane-val">${valText}</div>` +
          `</div>`
        );
      }).join('');

      $('blBwLabel').textContent = `共享 LPDDR 内存总线有效吞吐（上限 ${BW_CAP} MB/ms；各核总请求 ${rawBw} MB/ms）`;
      $('blBwVal').textContent = `${effBw.toFixed(0)} / ${BW_CAP} MB/ms${saturated ? '（已打满）' : ''}`;
      const bwFill = $('blBwFill');
      bwFill.style.width = `${((effBw / BW_CAP) * 100).toFixed(1)}%`;
      bwFill.className = 'bl-bw-fill' + (saturated ? ' is-cap' : '');

      $('blTotal').textContent = `${total.toFixed(2)} ms`;
      $('blSpeedup').textContent = `${speedup.toFixed(2)}×`;
      $('blMetricLbl').textContent = '有效内存带宽';
      $('blMetric').textContent = `${effBw.toFixed(0)} MB/ms`;

      const vEl = $('blVerdict');
      if (blThreads === 4) {
        vEl.textContent = '总线刚好打满（甜点）';
        vEl.className = 'hw-ok';
        $('blNote').textContent = '4 颗性能核带宽请求总计 36 MB/ms，已彻底吃满手机 30 MB/ms 的 LPDDR 总线，搬运时间降到物理底线 4.00 ms，叠 0.75 ms 同步得最优 4.75 ms。';
      } else if (blThreads < 4) {
        vEl.textContent = '总线仍有余量';
        vEl.className = 'hw-warn';
        $('blNote').textContent = `当前 ${blThreads} 线程合计吃到 ${effBw} MB/ms 带宽，搬运 120 MB 权重需 ${memMs.toFixed(2)} ms；增加至 4 线程可继续把总线带宽吃满。`;
      } else {
        vEl.textContent = '带宽锁死 · 净亏同步';
        vEl.className = 'hw-bad';
        const slowerPct = ((total / 4.75 - 1) * 100).toFixed(1);
        $('blNote').textContent = `整条 LPDDR 马路早在 4 线程就已堵死在 30 MB/ms！开到 ${blThreads} 线程搬运时间一毫秒都没降（仍是 4.00 ms），反倒多付了 ${syncMs.toFixed(2)} ms 同步与缓存争抢开销，总耗时升至 ${total.toFixed(2)} ms（比 4 线程慢 ${slowerPct}%）。`;
      }
    }
  }

  $('blModePrefill').onclick = () => { blMode = 'prefill'; renderBigLittle(); };
  $('blModeDecode').onclick = () => { blMode = 'decode'; renderBigLittle(); };
  $('blThreads').oninput = e => { blThreads = +e.target.value; renderBigLittle(); };
  all('[data-bl-t]').forEach(btn => {
    btn.onclick = () => { blThreads = +btn.dataset.blT; renderBigLittle(); };
  });
  renderBigLittle();

  // ===== Widget 2: 6-Op Graph Partition & Fallback Stepper =====
  const OPS = [
    { id: 1, name: 'RMSNorm',    cpu: 0.6, gpu: 0.3, npu: 0.2 },
    { id: 2, name: 'QKV MatMul', cpu: 6.0, gpu: 1.6, npu: 0.9 },
    { id: 3, name: 'RoPE',       cpu: 0.5, gpu: 0.2, npu: 0.2 },
    { id: 4, name: 'DynamicOp',  cpu: 0.8, gpu: 0.5, npu: null },
    { id: 5, name: 'FFN MatMul', cpu: 7.0, gpu: 1.8, npu: 1.0 },
    { id: 6, name: 'ResAdd',     cpu: 0.4, gpu: 0.2, npu: 0.2 },
  ];
  const CPU_BASE_TOTAL = 15.3;
  const COPY_PENALTY = 3.5;
  const MAX_TL_MS = 20.0;

  const GP_MODES = {
    cpu: {
      accLabel: '未使用加速器',
      place: ['cpu', 'cpu', 'cpu', 'cpu', 'cpu', 'cpu'],
      edgeIo: [0, 0, 0, 0, 0, 0],
      stepNotes: [
        'Op 1 (RMSNorm) 在 CPU 原地执行（0.6 ms），全程无需跨后端交接。',
        'Op 2 (QKV MatMul) 大矩阵乘在 CPU 上耗时 6.0 ms，纯算力较慢但零拷贝。',
        'Op 3 (RoPE) 直接复用上一算子 CPU 缓存结果（0.5 ms）。',
        'Op 4 (DynamicOp) CPU 100% 算子兜底，毫无障碍（0.8 ms）。',
        'Op 5 (FFN MatMul) CPU 耗时 7.0 ms，累计已达 14.9 ms。',
        'Op 6 (ResAdd) 收尾完成：全 CPU 单段共 15.3 ms，0 次跨区拷贝，作为参照基准线。',
      ],
    },
    gpu: {
      accLabel: 'GPU (Vulkan) 整图',
      place: ['acc', 'acc', 'acc', 'acc', 'acc', 'acc'],
      edgeIo: [0.6, 0, 0, 0, 0, 0.6],
      stepNotes: [
        '主机一次提交命令队列 (+0.6 ms)，Op 1 在 GPU 执行仅 0.3 ms（假设 Shader Pipeline 已缓存）。',
        'Op 2 大矩阵乘在 GPU 并行工作组上仅用 1.6 ms（比 CPU 快近 4 倍），中间结果留在 GPU 显存视图内。',
        'Op 3 (RoPE) 紧接在 GPU 上完成（0.2 ms），零跨区拷贝。',
        'Op 4 (DynamicOp) GPU 同样原生支持（0.5 ms），整张图保持 1 个连续子图不切分！',
        'Op 5 (FFN MatMul) GPU 仅用 1.8 ms，算力红利继续完整兑现。',
        'Op 6 完成并同步读回主机 (+0.6 ms)：全图总计仅 5.8 ms，相对全 CPU 实现真实 2.64× 提速！',
      ],
    },
    npu3: {
      accLabel: 'NPU (QNN/Neuron)',
      place: ['acc', 'acc', 'acc', 'fallback', 'acc', 'acc'],
      edgeIo: [0.5, 0, 0, 0, 0, 0.5],
      stepNotes: [
        'Split #1 提交至 NPU (+0.5 ms)，Op 1 定点执行仅 0.2 ms。',
        'Op 2 (QKV MatMul) 跑在 NPU 脉动阵列上快到惊人：仅 0.9 ms！',
        'Op 3 (RoPE) 在 NPU 完成（0.2 ms），前三步纯计算合计才 1.3 ms。',
        '关键拐点！调度器查 supports_op(NPU, Op 4) == false：被迫刷出 Split #1 并拷回 CPU (+3.5 ms)，在 CPU 算完 Op 4 (0.8 ms)！',
        '为了把 Op 5 送回 NPU，又触发第 2 次跨区拷贝 (+3.5 ms) 开启 Split #3！纯算力仅 1.0 ms，但两次搬运已白白烧掉 7.0 ms。',
        'Op 6 收尾读回 (+0.5 ms)：纯算力明明只有 3.3 ms，但跨区搬运与同步吃掉 8.0 ms（占 70.8%），总计 11.3 ms，远不如 GPU 整图！',
      ],
    },
    npu5: {
      accLabel: 'NPU (多处回退 · 5 段)',
      place: ['fallback', 'acc', 'fallback', 'fallback', 'acc', 'fallback'],
      edgeIo: [0, 0.3, 0, 0, 0.3, 0],
      stepNotes: [
        'Op 1 因量化格式不对齐被迫留在 CPU（0.6 ms），作为 Split #1。',
        '切入 NPU 算 Op 2 (0.9 ms)，触发第 1 次跨区拷贝 + 提交 (+3.8 ms)。',
        'Op 3 不受支持再次退回 CPU（0.5 ms），触发第 2 次跨区拷贝 (+3.5 ms)！',
        'Op 4 紧接留在 CPU 执行（0.8 ms），目前总耗时已冲到 10.1 ms。',
        '为给 Op 5 提速再次送回 NPU (1.0 ms)，触发第 3 次拷贝 + 提交 (+3.8 ms)——累计已达 14.9 ms！',
        'Op 6 退回 CPU 触发第 4 次拷贝 (+3.5 ms) + 计算 0.4 ms：总计 18.8 ms！开了 NPU 反比全 CPU (15.3 ms) 慢了 22.9%！',
      ],
    },
  };

  let gpMode = 'npu3';
  let gpStep = 4;
  const gpRoot = $('widget-graph-partition-stepper');

  function computeGpState(modeKey, step) {
    const cfg = GP_MODES[modeKey];
    let computeMs = 0;
    let copyIoMs = 0;
    let copyCount = 0;
    const copyAtOp = [false, false, false, false, false, false];

    for (let i = 0; i < 6; i++) {
      const prevDev = i > 0 ? (cfg.place[i - 1] === 'acc' ? 'acc' : 'cpu') : null;
      const curDev = cfg.place[i] === 'acc' ? 'acc' : 'cpu';
      const hasCopy = i > 0 && prevDev !== curDev;
      copyAtOp[i] = hasCopy;

      if (i < step) {
        const op = OPS[i];
        const opMs = curDev === 'cpu'
          ? op.cpu
          : (modeKey === 'gpu' ? op.gpu : op.npu);
        computeMs += opMs;
        copyIoMs += cfg.edgeIo[i];
        if (hasCopy) {
          copyIoMs += COPY_PENALTY;
          copyCount++;
        }
      }
    }
    return { computeMs, copyIoMs, totalMs: computeMs + copyIoMs, copyCount, copyAtOp };
  }

  function renderGraphPartition(step) {
    gpStep = step;
    const cfg = GP_MODES[gpMode];
    const st = computeGpState(gpMode, step);

    all('[data-gpmode]').forEach(b => b.setAttribute('aria-pressed', String(b.dataset.gpmode === gpMode)));
    $('gpStepNum').textContent = String(step);
    $('gpStepTitle').textContent = `Op ${step} · ${OPS[step - 1].name}`;
    $('gpAccLabel').textContent = cfg.accLabel;

    const cpuCells = [];
    const accCells = [];
    const bridgeCells = ['<span class="gp-bridge-lbl">跨区拷贝边界</span>'];

    for (let i = 0; i < 6; i++) {
      const op = OPS[i];
      const p = cfg.place[i];
      const isAcc = p === 'acc';
      const isCur = i + 1 === step;
      const isFuture = i + 1 > step;
      const ms = isAcc ? (gpMode === 'gpu' ? op.gpu : op.npu) : op.cpu;

      if (isAcc) {
        cpuCells.push('<div class="gp-op is-empty" aria-hidden="true"></div>');
        accCells.push(
          `<div class="gp-op is-acc${isCur ? ' is-cur' : ''}${isFuture ? ' is-future' : ''}">` +
            `<span class="gp-op-name">${op.name}</span><span class="gp-op-ms">${ms.toFixed(1)}ms</span>` +
          `</div>`
        );
      } else {
        const cls = p === 'fallback' ? 'is-fallback' : 'is-cpu';
        cpuCells.push(
          `<div class="gp-op ${cls}${isCur ? ' is-cur' : ''}${isFuture ? ' is-future' : ''}">` +
            `<span class="gp-op-name">${op.name}</span><span class="gp-op-ms">${ms.toFixed(1)}ms</span>` +
          `</div>`
        );
        accCells.push('<div class="gp-op is-empty" aria-hidden="true"></div>');
      }

      if (st.copyAtOp[i]) {
        const hit = i + 1 <= step;
        const dir = isAcc ? '↓拷入 +3.5' : '↑拷出 +3.5';
        bridgeCells.push(`<div class="gp-copy-pill ${hit ? 'is-hit' : 'is-dim'}">${dir}</div>`);
      } else {
        bridgeCells.push('<div class="gp-copy-pill is-none">·</div>');
      }
    }

    $('gpRowCpu').innerHTML = cpuCells.join('');
    $('gpRowAcc').innerHTML = accCells.join('');
    $('gpBridge').innerHTML = bridgeCells.join('');

    const cPct = Math.min(100, (st.computeMs / MAX_TL_MS) * 100);
    const xPct = Math.min(100 - cPct, (st.copyIoMs / MAX_TL_MS) * 100);
    $('gpBarCompute').style.width = `${cPct.toFixed(1)}%`;
    $('gpBarCopy').style.width = `${xPct.toFixed(1)}%`;
    $('gpTlSummary').textContent = `算力 ${st.computeMs.toFixed(1)} + 搬运/同步 ${st.copyIoMs.toFixed(1)} = ${st.totalMs.toFixed(1)} ms`;

    $('gpNote').textContent = cfg.stepNotes[step - 1];
    $('gpCumTotal').textContent = `${st.totalMs.toFixed(1)} ms`;
    const share = st.totalMs > 0 ? (st.copyIoMs / st.totalMs) * 100 : 0;
    $('gpCopyShare').textContent = `${share.toFixed(1)}%`;
    $('gpCopies').textContent = `${st.copyCount} 次`;

    const vsEl = $('gpVsCpu');
    if (step < 6) {
      vsEl.textContent = `推进中（${step}/6）`;
      vsEl.className = '';
    } else if (gpMode === 'cpu') {
      vsEl.textContent = '基准线 1.00×';
      vsEl.className = '';
    } else if (st.totalMs < CPU_BASE_TOTAL) {
      vsEl.textContent = `快 ${(CPU_BASE_TOTAL / st.totalMs).toFixed(2)}×`;
      vsEl.className = gpMode === 'gpu' ? 'hw-ok' : 'hw-warn';
    } else {
      vsEl.textContent = `反慢 ${(((st.totalMs - CPU_BASE_TOTAL) / CPU_BASE_TOTAL) * 100).toFixed(1)}%`;
      vsEl.className = 'hw-bad';
    }
  }

  const gpStepper = bindStepper({
    root: gpRoot,
    count: 6,
    start: 4,
    intervalMs: 2100,
    onStep: renderGraphPartition,
  });

  all('[data-gpmode]').forEach(btn => {
    btn.onclick = () => {
      gpMode = btn.dataset.gpmode;
      gpStepper.move(gpStep);
    };
  });
})();
