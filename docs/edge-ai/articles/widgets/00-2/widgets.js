(function initEdgeAi002Widgets() {
  /* ========================================================================
     1. Tokenizer & Chat Template Inspector Lab (32-entry teaching vocab)
     ======================================================================== */
  const tkRoot = $('widget-tokenizer-lab');
  if (tkRoot) {
    const TPL_SUBWORD_HEAD = [
      { txt: '<|im_start|>', id: 0, cls: 'ctrl', kind: '特殊控制标记', desc: '整串标记在词表里只占 1 个专用编号，告诉模型下面开始一段新角色内容。' },
      { txt: 'system', id: 3, cls: 'tpl', kind: '模板角色名', desc: '标明这一段是系统指令；用户在聊天界面通常看不到它。' },
      { txt: '\\n', id: 2, cls: 'tpl', kind: '模板换行符', desc: '分隔角色名与正文，照样占 1 个 Token 位置。' },
      { txt: '你是', id: 12, cls: 'tpl', kind: '系统提示子词', desc: '高频中文双字词整块收进词表，1 块仅占 1 个编号。' },
      { txt: '离线', id: 13, cls: 'tpl', kind: '系统提示子词', desc: '系统提示内容每次发问都会占去上下文名额（真实 App 里往往几十到几百个）。' },
      { txt: '助手', id: 14, cls: 'tpl', kind: '系统提示子词', desc: '高频中文双字词整块占 1 个编号。' },
      { txt: '<|im_end|>', id: 1, cls: 'ctrl', kind: '特殊控制标记', desc: '整串占 1 个专用编号，告诉模型系统段到这里结束。' },
      { txt: '\\n', id: 2, cls: 'tpl', kind: '模板换行符', desc: '分隔相邻角色段落。' },
      { txt: '<|im_start|>', id: 0, cls: 'ctrl', kind: '特殊控制标记', desc: '用户段起始控制符，占 1 个独立编号。' },
      { txt: 'user', id: 8, cls: 'tpl', kind: '模板角色名', desc: '标明下面紧跟着的是用户输入的内容。' },
      { txt: '\\n', id: 2, cls: 'tpl', kind: '模板换行符', desc: '分隔角色名与用户正文。' }
    ];
    const TPL_SUBWORD_TAIL = [
      { txt: '<|im_end|>', id: 1, cls: 'ctrl', kind: '特殊控制标记', desc: '标明用户输入到此结束；缺少它时模型容易把你的问题接着往下续写。' },
      { txt: '\\n', id: 2, cls: 'tpl', kind: '模板换行符', desc: '分隔用户段与助手段。' },
      { txt: '<|im_start|>', id: 0, cls: 'ctrl', kind: '特殊控制标记', desc: '助手段起始控制符。' },
      { txt: 'assistant', id: 11, cls: 'tpl', kind: '模板角色名', desc: '提醒模型接下来该以助手身份开口回答。' },
      { txt: '\\n', id: 2, cls: 'tpl', kind: '模板换行符', desc: '模型读完这个编号后，开始吐出回答的第 1 个 Token。' }
    ];

    function makeCharTokens(str, cls, kind, desc) {
      return Array.from(str).map(ch => ({
        txt: ch === ' ' ? '␣' : ch,
        id: ch.codePointAt(0),
        cls,
        kind,
        desc
      }));
    }

    const TPL_CHAR_HEAD = [
      TPL_SUBWORD_HEAD[0],
      ...makeCharTokens('system', 'tpl', '按单字切·角色名', '按单字切时，连“system”都被拆成了 6 个独立字符位置。'),
      TPL_SUBWORD_HEAD[2],
      ...makeCharTokens('你是离线助手', 'tpl', '按单字切·系统提示', '按单字切无法把“你是”“离线”“助手”合并成高频词块。'),
      TPL_SUBWORD_HEAD[6],
      TPL_SUBWORD_HEAD[7],
      TPL_SUBWORD_HEAD[8],
      ...makeCharTokens('user', 'tpl', '按单字切·角色名', '按单字切把“user”拆成 4 个位置。'),
      TPL_SUBWORD_HEAD[10]
    ];
    const TPL_CHAR_TAIL = [
      TPL_SUBWORD_TAIL[0],
      TPL_SUBWORD_TAIL[1],
      TPL_SUBWORD_TAIL[2],
      ...makeCharTokens('assistant', 'tpl', '按单字切·角色名', '按单字切把“assistant”拆成 9 个位置，序列急剧拉长。'),
      TPL_SUBWORD_TAIL[4]
    ];

    const SAMPLES = {
      haifeng: {
        raw: '海风',
        chars: 2,
        bytes: 6,
        subword: [
          { txt: '海', id: 4, cls: 'usr', kind: '用户输入子词', desc: '常用汉字，在教学词表里对应 #4；进入第 2 节后将按行号 4 查出向量 [2, 1, -1]。' },
          { txt: '风', id: 7, cls: 'usr', kind: '用户输入子词', desc: '常用汉字，在教学词表里对应 #7；进入第 2 节后将按行号 7 查出向量 [1, 0, 2]。' }
        ],
        noteOn: '你只敲了 2 个汉字，但套上极简对话模板后变成了 18 个 Token——用户输入仅占 11%，其余 89% 全是不可见的模板与系统指令。',
        noteOff: '去掉模板后，裸文本“海风”切出 2 个编号 [4, 7]，这正是后面查词向量表和算 2×3 矩阵乘法的起点。',
        noteChar: '切到“按单字切”后，套模板时连 system / user / assistant 和系统提示也被拆成单个字母与单字，位置数立刻暴涨。'
      },
      hello: {
        raw: 'hello world',
        chars: 11,
        bytes: 11,
        subword: [
          { txt: 'hello', id: 15, cls: 'usr', kind: '高频英文整词', desc: '5 个英文字母直接合并为 1 块子词积木（#15），省下 4 个位置。' },
          { txt: '␣world', id: 16, cls: 'usr', kind: '带空格英文整词', desc: '现代 BPE 分词器常把前导空格和后面的高频英文词打包成同一块（#16）。' }
        ],
        noteOn: '11 个英文字符裸切只要 2 个子词 Token（压缩 5.5 倍）；但套上对话模板后，照样多出 16 个隐形模板位置。',
        noteOff: '对比看：11 个字符的英文只占 2 个子词 Token，而按单字切需要 11 个位置——这就是子词词表大幅缩短英文序列的原因。',
        noteChar: '按单个字符切时，“hello world”占满 11 个位置（含中间空格），长度是子词切分的 5.5 倍。'
      },
      json: {
        raw: '{"id": 1024}',
        chars: 12,
        bytes: 12,
        subword: [
          { txt: '{"', id: 17, cls: 'usr', kind: 'JSON 符号组合', desc: '高频 JSON 开头符号在很多代码友好词表里会被合成 1 块。' },
          { txt: 'id', id: 18, cls: 'usr', kind: '标识符子词', desc: '高频字段名占 1 个编号。' },
          { txt: '":', id: 19, cls: 'usr', kind: '键值分隔符号', desc: '引号与冒号组合占 1 个编号。' },
          { txt: '␣', id: 20, cls: 'usr', kind: '独立空格', desc: '冒号后面的空格未能与数字合并，单独占 1 个编号。' },
          { txt: '10', id: 21, cls: 'usr', kind: '数字切片', desc: '许多模型会把长数字拆成 1–3 位小段（不同模型切法各异）。' },
          { txt: '24', id: 22, cls: 'usr', kind: '数字切片', desc: '后两位数字“24”单独占 1 个编号。' },
          { txt: '}', id: 23, cls: 'usr', kind: '右花括号', desc: '结尾符号单独占 1 个编号。' }
        ],
        noteOn: '同样约 12 个字符，这段 JSON 裸切出 7 个 Token，套模板后变成 23 个——代码、标点和数字串比日常英文更吃上下文预算。',
        noteOff: '与上一组“hello world”（11 字符 → 2 Token）对比：只多了 1 个字符，Token 却暴涨到 3.5 倍！这直接证明字符串长度不能当预算。',
        noteChar: '按单字切把 12 个字符全部拆开，裸切 12 个位置，套模板后高达 47 个位置。'
      },
      rare: {
        raw: '海风礁2026',
        chars: 7,
        bytes: 13,
        subword: [
          { txt: '海', id: 4, cls: 'usr', kind: '用户输入子词', desc: '常用字直接命中词表 #4。' },
          { txt: '风', id: 7, cls: 'usr', kind: '用户输入子词', desc: '常用字直接命中词表 #7。' },
          { txt: '<0xE7>', id: 26, cls: 'byte', kind: 'UTF-8 字节兜底 (1/3)', desc: '“礁”未收进教学 32 项词表，自动拆成真实 UTF-8 三字节 0xE7 0xA4 0x81，绝不报未知词。' },
          { txt: '<0xA4>', id: 27, cls: 'byte', kind: 'UTF-8 字节兜底 (2/3)', desc: '“礁”的第 2 个 UTF-8 字节；吐字时必须等齐全部 3 个字节才能拼回屏幕上的“礁”。' },
          { txt: '<0x81>', id: 28, cls: 'byte', kind: 'UTF-8 字节兜底 (3/3)', desc: '“礁”的第 3 个 UTF-8 字节；词表偏小的英文优先模型遇到不少汉字时就会这样膨胀。' },
          { txt: '20', id: 24, cls: 'usr', kind: '数字切片', desc: '年份前两位“20”占 1 个编号。' },
          { txt: '26', id: 25, cls: 'usr', kind: '数字切片', desc: '年份后两位“26”占 1 个编号。' }
        ],
        noteOn: '点一下标红虚线的 3 个字节块：词表里没收录“礁”，模型自动退回 UTF-8 字节（0xE7/0xA4/0x81），1 个字吃了 3 个 Token。',
        noteOff: '生僻字“礁” 1 个汉字拆成了 3 个字节 Token（总计 7 个）。这也是早期小词表英文模型跑中文特别费上下文、速度变慢的根因。',
        noteChar: '表面看按单字切只有 7 格，但前提是词表得把十万个 Unicode 字符全塞进去——那会让词向量表暴涨，所以现代模型改用有限词表 + 256 字节兜底。'
      }
    };

    let sampleKey = 'haifeng';
    let useTpl = true;
    let gran = 'subword';
    let selIdx = 0;

    const pill = $('tkModePill');
    const rawText = $('tkRawText');
    const rawMeta = $('tkRawMeta');
    const chipsBox = $('tkChips');
    const inspector = $('tkInspector');
    const charOut = $('tkCharCount');
    const bareOut = $('tkBareCount');
    const totalOut = $('tkTotalCount');
    const noteBox = $('tkNote');
    const tplToggle = $('tkTplToggle');

    function buildTokens() {
      const s = SAMPLES[sampleKey];
      const bare = gran === 'subword'
        ? s.subword
        : makeCharTokens(s.raw, 'usr', '按单字切·用户输入', '按单个字符逐个切开，此处显示其 Unicode 码点供区分。');
      let list = bare;
      if (useTpl) {
        list = gran === 'subword'
          ? [...TPL_SUBWORD_HEAD, ...bare, ...TPL_SUBWORD_TAIL]
          : [...TPL_CHAR_HEAD, ...bare, ...TPL_CHAR_TAIL];
      }
      return { s, bare, list };
    }

    function renderInspector(tok, idx, total) {
      if (!tok) return;
      const idPrefix = gran === 'char' && tok.cls !== 'ctrl' && tok.txt !== '\\n' ? 'U+' + tok.id.toString(16).toUpperCase().padStart(4, '0') : '#' + tok.id;
      inspector.innerHTML =
        `<span class="tk-ins-tag ${tok.cls}">位置 ${idx + 1}/${total} · ${tok.kind}</span>` +
        `<strong><code>${escapeText(tok.txt)}</code>（${idPrefix}）</strong>` +
        `<span>${escapeText(tok.desc)}</span>`;
    }

    function escapeText(str) {
      return String(str).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
    }

    function renderTk() {
      const { s, bare, list } = buildTokens();
      pill.textContent = (gran === 'subword' ? '子词积木' : '按单字切') + ' · ' + (useTpl ? '含对话模板' : '裸文本');
      rawText.textContent = s.raw;
      rawMeta.textContent = `${s.chars} 字符 · UTF-8 占 ${s.bytes} 字节`;

      // Default selection points to first user or byte token so reader sees meaningful detail immediately
      if (selIdx < 0 || selIdx >= list.length) {
        const preferred = list.findIndex(t => t.cls === 'byte');
        const firstUsr = list.findIndex(t => t.cls === 'usr');
        selIdx = preferred >= 0 ? preferred : (firstUsr >= 0 ? firstUsr : 0);
      }

      chipsBox.innerHTML = '';
      list.forEach((tok, idx) => {
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = `tk-chip ${tok.cls}${idx === selIdx ? ' is-sel' : ''}`;
        btn.setAttribute('role', 'listitem');
        const idTag = gran === 'char' && tok.cls !== 'ctrl' && tok.txt !== '\\n' ? '' : `<small>#${tok.id}</small>`;
        btn.innerHTML = `<span>${escapeText(tok.txt)}</span>${idTag}`;
        btn.onclick = () => {
          selIdx = idx;
          all('.tk-chip', chipsBox).forEach((el, i) => el.classList.toggle('is-sel', i === idx));
          renderInspector(tok, idx, list.length);
        };
        chipsBox.appendChild(btn);
      });

      renderInspector(list[selIdx], selIdx, list.length);

      charOut.textContent = `${s.chars} 字符`;
      bareOut.textContent = `${bare.length} 个`;
      if (useTpl) {
        const hidden = list.length - bare.length;
        const pct = Math.round((hidden / list.length) * 100);
        totalOut.textContent = `${list.length} 个（隐形占 ${pct}%）`;
      } else {
        totalOut.textContent = `${list.length} 个（未套模板）`;
      }

      if (gran === 'char') noteBox.textContent = s.noteChar;
      else noteBox.textContent = useTpl ? s.noteOn : s.noteOff;
    }

    function resetSelectionForCurrent() {
      selIdx = -1;
      renderTk();
    }

    all('.tk-presets button', tkRoot).forEach(btn => {
      btn.onclick = () => {
        sampleKey = btn.dataset.sample;
        all('.tk-presets button', tkRoot).forEach(b => b.setAttribute('aria-pressed', String(b === btn)));
        resetSelectionForCurrent();
      };
    });
    all('.tk-seg button', tkRoot).forEach(btn => {
      btn.onclick = () => {
        gran = btn.dataset.gran;
        all('.tk-seg button', tkRoot).forEach(b => b.setAttribute('aria-pressed', String(b === btn)));
        resetSelectionForCurrent();
      };
    });
    tplToggle.onchange = () => {
      useTpl = tplToggle.checked;
      resetSelectionForCurrent();
    };

    resetSelectionForCurrent();
  }

  /* ========================================================================
     2. Matrix Multiplication Hand-Calc Stepper + Counterfactual Dimensions
     ======================================================================== */
  const mmRoot = $('widget-matmul-stepper');
  if (mmRoot) {
    const W_VALID = [[1, 3], [2, -1], [-1, 2]];
    const W_BAD = [[1, 3], [2, -1], [-1, 2], [4, 4]];

    const MODES = {
      m2: {
        valid: true,
        labelsX: ['海', '风'],
        X: [[2, 1, -1], [1, 0, 2]],
        W: W_VALID,
        Y: [[5, 3], [-1, 7]],
        shapeX: '(2, 3)',
        shapeW: '(3, 2)',
        shapeY: '(2, 2)',
        noteOverview: '先看尺寸：X(2, 3) × W(3, 2) 内维都是 3，合法输出 Y(2, 2)。点“下一步”或直接点右侧 Y 的任意一格，逐项核对手算过程。'
      },
      m4: {
        valid: true,
        labelsX: ['海', '风', '吹', '过'],
        X: [[2, 1, -1], [1, 0, 2], [0, 2, 1], [-1, 1, 1]],
        W: W_VALID,
        Y: [[5, 3], [-1, 7], [3, 0], [0, -2]],
        shapeX: '(4, 3)',
        shapeW: '(3, 2)',
        shapeY: '(4, 2)',
        noteOverview: '对比静态 vs 动态：输入拉长到 4 词，权重 W 仍是 6 个数纹丝不动，动态激活 X、Y 与乘法量精准翻倍；且前两行 [5, 3] 和 [-1, 7] 完全不变。'
      },
      bad: {
        valid: false,
        labelsX: ['海', '风'],
        X: [[2, 1, -1], [1, 0, 2]],
        W: W_BAD,
        Y: null,
        shapeX: '(2, 3)',
        shapeW: '(4, 2)',
        shapeY: '✗ 非法',
        noteOverview: '内维不匹配反例：X 每行只有 3 个数 [1, 0, 2]，W 每列却有 4 个数 [3, -1, 2, 4]，第 4 项找不到搭档，直接报错无法相乘。'
      }
    };

    let modeKey = 'm2';
    let pos = 1;
    let timer = null;

    const phaseEl = $('mmPhase');
    const shapeXEl = $('mmShapeX');
    const shapeWEl = $('mmShapeW');
    const shapeYEl = $('mmShapeY');
    const gridX = $('mmGridX');
    const gridW = $('mmGridW');
    const gridY = $('mmGridY');
    const formulaEl = $('mmFormula');
    const statW = $('mmStatW');
    const statAct = $('mmStatAct');
    const statMul = $('mmStatMul');
    const statOk = $('mmStatOk');
    const statusBox = $('mmStatusBox');
    const noteEl = $('mmNote');

    const slider = mmRoot.querySelector('[data-step-range]');
    const stepNo = mmRoot.querySelector('[data-step-no]');
    const btnReset = mmRoot.querySelector('[data-reset]');
    const btnPrev = mmRoot.querySelector('[data-prev]');
    const btnPlay = mmRoot.querySelector('[data-play]');
    const btnNext = mmRoot.querySelector('[data-next]');
    const speedSel = mmRoot.querySelector('[data-speed]');

    all('[data-icon]', mmRoot).forEach(el => {
      if (!el.querySelector('svg')) el.insertAdjacentHTML('afterbegin', icon(el.dataset.icon));
    });

    function totalSteps() {
      const m = MODES[modeKey];
      return m.valid ? 1 + m.X.length * 2 : 1;
    }

    function pause() {
      if (timer) {
        clearInterval(timer);
        timer = null;
      }
      if (btnPlay) {
        btnPlay.innerHTML = icon('play');
        btnPlay.setAttribute('aria-label', pos === totalSteps() ? '重新播放' : '自动播放');
      }
    }
    registerPause(pause);

    function fmtNum(n) { return n < 0 ? `(${n})` : String(n); }

    function renderMm() {
      const m = MODES[modeKey];
      const count = totalSteps();
      pos = Math.min(count, Math.max(1, pos));

      shapeXEl.textContent = m.shapeX;
      shapeWEl.textContent = m.shapeW;
      shapeYEl.textContent = m.shapeY;

      // Active (row, col) when pos >= 2 in valid mode
      const activeIdx = m.valid && pos >= 2 ? pos - 2 : -1;
      const activeR = activeIdx >= 0 ? Math.floor(activeIdx / 2) : -1;
      const activeC = activeIdx >= 0 ? activeIdx % 2 : -1;

      // Render X
      gridX.innerHTML = '';
      m.X.forEach((row, r) => {
        const rw = document.createElement('div');
        const isHit = m.valid ? r === activeR : r === 1;
        rw.className = 'mm-row-wrap' + (isHit ? ' row-hit' : '');
        const lbl = document.createElement('span');
        lbl.className = 'mm-row-lbl';
        lbl.textContent = m.labelsX[r];
        rw.appendChild(lbl);
        row.forEach(val => {
          const cell = document.createElement('div');
          cell.className = 'mm-cell' + (m.valid && activeR >= 0 && !isHit ? ' is-dim' : '');
          cell.textContent = String(val);
          rw.appendChild(cell);
        });
        gridX.appendChild(rw);
      });

      // Render W grouped by columns so active column highlights as a clean vertical strip
      gridW.innerHTML = '';
      const wGrid = document.createElement('div');
      wGrid.className = 'mm-grid-w';
      for (let c = 0; c < 2; c++) {
        const cw = document.createElement('div');
        const isHit = m.valid ? c === activeC : c === 1;
        cw.className = 'mm-col-wrap' + (isHit ? ' col-hit' : '');
        m.W.forEach((wRow, r) => {
          const cell = document.createElement('div');
          let cls = 'mm-cell';
          if (!m.valid && r === 3) cls += ' is-bad';
          else if (m.valid && activeC >= 0 && !isHit) cls += ' is-dim';
          cell.className = cls;
          cell.textContent = String(wRow[c]);
          cw.appendChild(cell);
        });
        wGrid.appendChild(cw);
      }
      gridW.appendChild(wGrid);

      // Render Y
      gridY.innerHTML = '';
      if (!m.valid) {
        const box = document.createElement('div');
        box.className = 'mm-bad-box';
        box.innerHTML = '<strong>✗ 无法配对：内维 3 ≠ 4</strong>左表每行 3 个数，右表每列 4 个数，第 4 行数值落单，算不下去。';
        gridY.appendChild(box);
      } else {
        const yGrid = document.createElement('div');
        yGrid.className = 'mm-y-grid';
        m.Y.forEach((yRow, r) => {
          yRow.forEach((val, c) => {
            const cellIdx = r * 2 + c;
            const stepForCell = cellIdx + 2;
            const isAct = cellIdx === activeIdx;
            const isDone = pos === 1 || cellIdx <= activeIdx;
            const btn = document.createElement('button');
            btn.type = 'button';
            btn.className = 'mm-y-btn' + (isAct ? ' is-active' : (isDone ? ' is-done' : ''));
            btn.textContent = isDone ? String(val) : '·';
            btn.setAttribute('aria-label', `点击查看 Y[${r}][${c}] 的计算过程`);
            btn.onclick = () => {
              pause();
              pos = stepForCell;
              renderMm();
            };
            yGrid.appendChild(btn);
          });
        });
        gridY.appendChild(yGrid);
      }

      // Formula + phase + metrics + note
      formulaEl.classList.toggle('is-bad', !m.valid);
      statusBox.classList.remove('ok', 'bad');

      if (!m.valid) {
        phaseEl.textContent = '反例 · 内维 3 ≠ 4 报错';
        formulaEl.innerHTML =
          `<div>尝试配对：(1 × 3) + (0 × -1) + (2 × 2) + (<strong>? × 4</strong>) → <strong>算不下去！</strong></div>` +
          `<small>检查口诀：并排写 (2, <strong>3</strong>) × (<strong>4</strong>, 2)，紧挨的中间两数不相等，直接非法。</small>`;
        statW.textContent = '8 个（错误维度）';
        statAct.textContent = 'X 有 6 个 · Y 无法生成';
        statMul.textContent = '中止';
        statOk.textContent = '✗ 非法 · 3 ≠ 4';
        statusBox.classList.add('bad');
        noteEl.textContent = m.noteOverview;
      } else {
        const totalCells = m.X.length * 2;
        const totalMuls = totalCells * 3;
        const doneCells = pos === 1 ? 0 : (pos - 1);
        const doneMuls = doneCells * 3;
        const xElems = m.X.length * 3;
        const yElems = m.Y.length * 2;
        const scaleTag = modeKey === 'm4' ? '（精准 2×）' : '';

        statW.textContent = '6 个（纹丝不动）';
        statAct.textContent = `${xElems} + ${yElems} = ${xElems + yElems} 个${scaleTag}`;
        statMul.textContent = `${doneMuls} / ${totalMuls} 次${scaleTag}`;
        statOk.textContent = `✓ 合法 · ${m.shapeY}`;
        statusBox.classList.add('ok');

        if (pos === 1) {
          phaseEl.textContent = `第 1 步 · 尺寸对齐概览`;
          formulaEl.innerHTML =
            `<div>尺寸规则：<span class="f-x">${m.shapeX}</span> × <span class="f-w">${m.shapeW}</span> = <span class="f-y">${m.shapeY}</span>（内维 3 = 3 消去，外维保留）</div>` +
            `<small>点击“下一步”按顺序逐格算，或直接点右侧 Y 里的任意格子跳算。</small>`;
          noteEl.textContent = m.noteOverview;
        } else {
          const rowVals = m.X[activeR];
          const colVals = [m.W[0][activeC], m.W[1][activeC], m.W[2][activeC]];
          const prods = [rowVals[0] * colVals[0], rowVals[1] * colVals[1], rowVals[2] * colVals[2]];
          const sum = prods[0] + prods[1] + prods[2];
          phaseEl.textContent = `第 ${pos} 步 · 计算 Y[${activeR}][${activeC}]`;
          formulaEl.innerHTML =
            `<div><span class="f-y">Y[${activeR}][${activeC}]</span> = ` +
            `<span class="f-x">${fmtNum(rowVals[0])}</span>×<span class="f-w">${fmtNum(colVals[0])}</span> + ` +
            `<span class="f-x">${fmtNum(rowVals[1])}</span>×<span class="f-w">${fmtNum(colVals[1])}</span> + ` +
            `<span class="f-x">${fmtNum(rowVals[2])}</span>×<span class="f-w">${fmtNum(colVals[2])}</span> = ` +
            `${prods[0]} + ${fmtNum(prods[1])} + ${fmtNum(prods[2])} = <span class="f-y">${sum}</span></div>` +
            `<small>抽 X 第 ${activeR} 行“${m.labelsX[activeR]}” [${rowVals.join(', ')}] 与 W 第 ${activeC} 列 [${colVals.join(', ')}] 做点积（3 次乘法 + 2 次加法）。</small>`;
          if (modeKey === 'm4' && activeR <= 1) {
            noteEl.textContent = `注意：即使后面多加了“吹”“过”，算出的 Y[${activeR}][${activeC}] = ${sum} 和 2 词时一模一样——说明普通矩阵乘法里各行独立，前后词还没互相看。`;
          } else if (pos === count) {
            noteEl.textContent = `全部 ${totalCells} 个格子手算完成！总计 ${totalMuls} 次乘法 + ${totalCells * 2} 次加法。试试切换到顶部其他模式对照动态膨胀或非法维度。`;
          } else {
            noteEl.textContent = `正在填写“${m.labelsX[activeR]}”的第 ${activeC} 维新特征：每次只读左表 1 行与右表 1 列，对应相乘再相加。`;
          }
        }
      }

      // Sync playbar controls
      slider.max = String(count);
      slider.value = String(pos);
      slider.disabled = !m.valid;
      if (typeof paintRange === 'function') paintRange(slider);
      stepNo.textContent = m.valid ? `${pos} / ${count}` : '反例';
      btnPrev.disabled = !m.valid || pos <= 1;
      btnNext.disabled = !m.valid || pos >= count;
      btnPlay.disabled = !m.valid;
      btnReset.disabled = m.valid && pos === 1;
      if (pos === count || !m.valid) pause();
    }

    function setMode(nextKey) {
      pause();
      modeKey = nextKey;
      pos = 1;
      all('.mm-modes button', mmRoot).forEach(b => b.setAttribute('aria-pressed', String(b.dataset.mode === nextKey)));
      renderMm();
    }

    all('.mm-modes button', mmRoot).forEach(btn => {
      btn.onclick = () => setMode(btn.dataset.mode);
    });

    btnReset.onclick = () => {
      pause();
      if (!MODES[modeKey].valid) setMode('m2');
      else { pos = 1; renderMm(); }
    };
    btnPrev.onclick = () => { pause(); pos = Math.max(1, pos - 1); renderMm(); };
    btnNext.onclick = () => { pause(); pos = Math.min(totalSteps(), pos + 1); renderMm(); };
    slider.oninput = () => { pause(); pos = Number(slider.value); renderMm(); };
    btnPlay.onclick = () => {
      if (!MODES[modeKey].valid) return;
      if (timer) { pause(); return; }
      if (pos >= totalSteps()) { pos = 1; renderMm(); }
      btnPlay.innerHTML = icon('pause');
      btnPlay.setAttribute('aria-label', '暂停播放');
      const rate = Number(speedSel.value) || 1;
      timer = setInterval(() => {
        pos += 1;
        renderMm();
      }, Math.round(1350 / rate));
    };
    speedSel.onchange = () => {
      if (timer) { pause(); btnPlay.click(); }
    };

    renderMm();
  }
})();
