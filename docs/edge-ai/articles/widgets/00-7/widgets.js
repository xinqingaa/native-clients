(function init007Widgets(){
  // ===== Widget 1: mmap() vs read() 5-stage Lifecycle Stepper =====
  const MAX_GIB = 4.2;
  const STAGES = [
    {
      title: 'App 启动（尚未加载模型）',
      mmap: {
        vss: 0.45, file: 0.04, anon: 0.22, pss: '0.26 GiB', lat: '—', copy: '0 次', risk: '安全', riskCls: 'mm-ok',
        note: '仅运行 App 自身界面与运行时基线（约 0.22 GiB 匿名堆），模型文件仍静静躺在手机闪存上。',
      },
      read: {
        vss: 0.45, file: 0.04, anon: 0.22, pss: '0.26 GiB', lat: '—', copy: '0 次', risk: '安全', riskCls: 'mm-ok',
        note: '仅运行 App 自身界面与运行时基线（约 0.22 GiB 匿名堆），两种加载方式此时起点完全相同。',
      },
    },
    {
      title: '打开 1.80 GiB 模型文件',
      mmap: {
        vss: 2.25, file: 0.06, anon: 0.22, pss: '0.28 GiB', lat: '≈ 20 ms（秒开）', copy: '0 次拷贝', risk: '极稳', riskCls: 'mm-ok',
        note: 'mmap 秒开真相：仅解析头部元数据并建立虚拟映射，VSS 立刻飙升 +1.80 GiB，但 1 字节权重都还没读进物理内存条，真实物理 PSS 几乎纹丝不动！',
      },
      read: {
        vss: 2.25, file: 1.84, anon: 2.02, pss: '2.06 GiB+', lat: '≈ 2–4 秒（死等）', copy: '整份 1.80 GiB 拷贝', risk: '已偏紧', riskCls: 'mm-warn',
        note: '传统 read() 必须等闪存把 1.80 GiB 经内核页缓存逐字节拷进进程私有匿名堆：启动卡顿数秒，且物理匿名脏页立刻冲上 2.02 GiB！',
      },
    },
    {
      title: '创建 8K Context（静态预留 KV 池）',
      mmap: {
        vss: 2.71, file: 0.06, anon: 0.68, pss: '0.74 GiB', lat: '≈ 15 ms', copy: '0 次拷贝', risk: '安全', riskCls: 'mm-ok',
        note: 'Context 在堆上划出 0.46 GiB 可写 KV-Cache 槽位池（属于不可丢弃的匿名脏页）；此时模型权重依然躺在闪存里尚未触发缺页。',
      },
      read: {
        vss: 2.71, file: 1.84, anon: 2.48, pss: '2.52 GiB+', lat: '≈ 15 ms', copy: '已拷 1.80 GiB', risk: '偏紧', riskCls: 'mm-warn',
        note: '在 1.80 GiB 私有拷贝权重之上再叠 0.46 GiB 匿名 KV 池，不可丢弃的私有匿名脏页已高达 2.48 GiB，8 GB 手机余量告急。',
      },
    },
    {
      title: '完成首轮推理（触摸全 28 层权重）',
      mmap: {
        vss: 2.97, file: 1.84, anon: 0.94, pss: '2.78 GiB', lat: '首轮略慢（缺页）', copy: '0 次（共享页缓存）', risk: '可控', riskCls: 'mm-ok',
        note: '首轮 Prefill 扫过全 28 层权重触发按需缺页，内核将 1.80 GiB 权重零拷贝调入只读文件页，同时叠加 0.26 GiB Prefill 匿名工作区，真实 PSS 此时才真正涨齐！',
      },
      read: {
        vss: 2.97, file: 1.84, anon: 2.74, pss: '2.78 GiB+', lat: '首轮无缺页', copy: '已拷 1.80 GiB', risk: '高危', riskCls: 'mm-bad',
        note: '表面上总 PSS 看起来和 mmap 差不多，但致命差异藏在构成里：read() 把全部 2.74 GiB 都压成了不可丢弃的红色匿名脏页！',
      },
    },
    {
      title: '切后台拍照 · 手机触发内存告急',
      mmap: {
        vss: 2.97, file: 0.45, anon: 0.72, pss: '1.17 GiB', lat: '切回再按需缺页', copy: '0 次拷贝', risk: '保命存活', riskCls: 'mm-ok',
        note: '核心护城河生效：内核静默丢弃了 1.39 GiB 只读权重文件页（闪存有原件），真实 PSS 骤降回 1.17 GiB，App 稳稳保命不死；切回再发问只需按需缺页读回。',
      },
      read: {
        vss: 2.97, file: 0.10, anon: 2.52, pss: '2.62 GiB', lat: '直接重启重载', copy: '全部作废', risk: '触发 LMK 强杀', riskCls: 'mm-bad',
        note: '惨烈对照：私有匿名堆里的权重没有磁盘映射原件，内核一字节也扔不掉！面对 2.52 GiB 搬不动的红色匿名脏页，Android LMK 只能优先强杀整个进程。',
      },
    },
  ];

  let mmMode = 'mmap';
  let mmStep = 2;
  const mmRoot = $('widget-mmap-lifecycle-stepper');

  function renderMmap(step) {
    mmStep = step;
    const st = STAGES[step - 1];
    const d = st[mmMode];

    $('mmStepNum').textContent = String(step);
    $('mmStepTitle').textContent = st.title;
    $('mmModeMmap').setAttribute('aria-pressed', String(mmMode === 'mmap'));
    $('mmModeRead').setAttribute('aria-pressed', String(mmMode === 'read'));

    $('mmVssVal').textContent  = `${d.vss.toFixed(2)} GiB`;
    $('mmFileVal').textContent = `${d.file.toFixed(2)} GiB`;
    $('mmAnonVal').textContent = `${d.anon.toFixed(2)} GiB`;

    $('mmVssBar').style.width  = `${Math.min(100, (d.vss / MAX_GIB) * 100).toFixed(1)}%`;
    $('mmFileBar').style.width = `${Math.min(100, (d.file / MAX_GIB) * 100).toFixed(1)}%`;
    $('mmAnonBar').style.width = `${Math.min(100, (d.anon / MAX_GIB) * 100).toFixed(1)}%`;

    $('mmNote').textContent    = d.note;
    $('mmLatency').textContent = d.lat;
    $('mmPss').textContent     = d.pss;
    $('mmCopy').textContent    = d.copy;
    const riskEl = $('mmRisk');
    riskEl.textContent = d.risk;
    riskEl.className = d.riskCls;
  }

  const mmStepper = bindStepper({
    root: mmRoot,
    count: STAGES.length,
    start: 2,
    intervalMs: 2200,
    onStep: renderMmap,
  });
  $('mmModeMmap').onclick = () => { mmMode = 'mmap'; mmStepper.move(mmStep); };
  $('mmModeRead').onclick = () => { mmMode = 'read'; mmStepper.move(mmStep); };

  // ===== Widget 2: 3x4 Tensor Stride, Zero-Copy Transpose & Slice Lab =====
  const ORIG_BUF = [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11];
  const COPY_BUF = [0, 4, 8, 1, 5, 9, 2, 6, 10, 3, 7, 11];

  const TS_MODES = {
    orig:  { rows: 3, cols: 4, start: 0, s0: 4, s1: 1, buf: ORIG_BUF, isCopy: false, defR: 1, defC: 2, cont: true,  bufText: '原内存 Buffer #0' },
    tview: { rows: 4, cols: 3, start: 0, s0: 1, s1: 4, buf: ORIG_BUF, isCopy: false, defR: 2, defC: 1, cont: false, bufText: '共享原内存 Buffer #0（零拷贝）' },
    tcopy: { rows: 4, cols: 3, start: 0, s0: 3, s1: 1, buf: COPY_BUF, isCopy: true,  defR: 2, defC: 1, cont: true,  bufText: '新分配连续 Buffer #1（已复制）' },
    slice: { rows: 2, cols: 2, start: 5, s0: 4, s1: 2, buf: ORIG_BUF, isCopy: false, defR: 1, defC: 1, cont: false, bufText: '共享原内存 Buffer #0（非零起点）' },
  };

  const tsState = { mode: 'orig', bytes: 2, r: 1, c: 2 };

  function renderTensorLab() {
    const cfg = TS_MODES[tsState.mode];
    const elemBytes = tsState.bytes;
    const selOff = cfg.start + tsState.r * cfg.s0 + tsState.c * cfg.s1;
    const selVal = cfg.buf[selOff];
    const selByteOff = selOff * elemBytes;

    all('[data-tsmode]').forEach(b => b.setAttribute('aria-pressed', String(b.dataset.tsmode === tsState.mode)));
    all('[data-tsbytes]').forEach(b => b.setAttribute('aria-pressed', String(+b.dataset.tsbytes === elemBytes)));

    $('tsShapeMeta').textContent = `shape=(${cfg.rows},${cfg.cols}) · stride=(${cfg.s0},${cfg.s1}) · start=${cfg.start}`;
    const badge = $('tsBufBadge');
    badge.textContent = cfg.bufText;
    badge.className = 'ts-buf-badge' + (cfg.isCopy ? ' is-copy' : '');

    // Build sequential scan order map: physOff -> 1-based visit index
    const visitOrder = new Map();
    const scanSeq = [];
    let ord = 1;
    for (let r = 0; r < cfg.rows; r++) {
      for (let c = 0; c < cfg.cols; c++) {
        const off = cfg.start + r * cfg.s0 + c * cfg.s1;
        visitOrder.set(off, ord++);
        scanSeq.push(off);
      }
    }

    // Render left logical 2D matrix
    const mat = $('tsMatrix');
    mat.style.gridTemplateColumns = `repeat(${cfg.cols}, minmax(0, 1fr))`;
    const cellsHtml = [];
    for (let r = 0; r < cfg.rows; r++) {
      for (let c = 0; c < cfg.cols; c++) {
        const off = cfg.start + r * cfg.s0 + c * cfg.s1;
        const val = cfg.buf[off];
        const isSel = r === tsState.r && c === tsState.c;
        cellsHtml.push(
          `<button type="button" class="ts-cell${isSel ? ' is-sel' : ''}" data-r="${r}" data-c="${c}">` +
            `<span class="tc-v">${val}</span><span class="tc-rc">(${r},${c})</span>` +
          `</button>`
        );
      }
    }
    mat.innerHTML = cellsHtml.join('');
    all('.ts-cell', mat).forEach(btn => {
      btn.onclick = () => {
        tsState.r = +btn.dataset.r;
        tsState.c = +btn.dataset.c;
        renderTensorLab();
      };
    });

    // Render right 12-slot linear physical memory strip
    $('tsMemGrid').innerHTML = cfg.buf.map((v, off) => {
      const inView = visitOrder.has(off);
      const isSel = off === selOff;
      const cls = 'ts-slot ' + (isSel ? 'is-sel' : inView ? 'in-view' : 'out-view');
      const ordTag = inView ? `<span class="ts-ord">#${visitOrder.get(off)}</span>` : '';
      return (
        `<div class="${cls}">` +
          ordTag +
          `<span class="tm-off">+${off}</span>` +
          `<span class="tm-v">${v}</span>` +
          `<span class="tm-byte">${off * elemBytes}B</span>` +
        `</div>`
      );
    }).join('');

    const seqPreview = scanSeq.join(' → ');
    $('tsScanLine').innerHTML = cfg.cont
      ? `<span class="jump-ok">顺序扫描物理偏移：${seqPreview}（逐格 +1 紧密相邻）</span>`
      : `<span class="jump-warn">顺序扫描物理偏移：${seqPreview}（地址跨步跳跃！）</span>`;

    $('tsFormula').innerHTML =
      `元素偏移 = 起点 ${cfg.start} + r(${tsState.r}) × ${cfg.s0} + c(${tsState.c}) × ${cfg.s1} = <b>${selOff}</b>（取出数值 <b>${selVal}</b>）<br>` +
      `字节偏移 = base + ${selOff} × ${elemBytes} B = <b>base + ${selByteOff} 字节</b>（字节步长 nb = (${cfg.s0 * elemBytes} B, ${cfg.s1 * elemBytes} B)）`;

    $('tsCurCoord').textContent = `(${tsState.r}, ${tsState.c}) = ${selVal}`;
    $('tsElemOff').textContent  = `+${selOff} 元素`;
    $('tsByteOff').textContent  = `+${selByteOff} B`;
    $('tsContVal').textContent  = cfg.cont ? '✓ 连续（SIMD 直读）' : '× 非连续（需跨步/复制）';
    $('tsContBox').className    = cfg.cont ? 'cont-ok' : 'cont-bad';
  }

  all('[data-tsmode]').forEach(btn => {
    btn.onclick = () => {
      tsState.mode = btn.dataset.tsmode;
      tsState.r = TS_MODES[tsState.mode].defR;
      tsState.c = TS_MODES[tsState.mode].defC;
      renderTensorLab();
    };
  });
  all('[data-tsbytes]').forEach(btn => {
    btn.onclick = () => {
      tsState.bytes = +btn.dataset.tsbytes;
      renderTensorLab();
    };
  });
  $('tsReset').onclick = () => {
    tsState.mode = 'orig';
    tsState.bytes = 2;
    tsState.r = 1;
    tsState.c = 2;
    renderTensorLab();
  };
  renderTensorLab();
})();
