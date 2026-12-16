(function initEdgeAi001Widgets() {
  /* ========================================================================
     1. Four-Pane Session State Tracker ("海风" in UI, input, memory & disk)
     ======================================================================== */
  const stRoot = $('widget-session-state');
  if (stRoot) {
    const MAX_KV = 29;
    const STEPS = [
      {
        phase: '第 1 步 · 打开 App 加载模型',
        uiTag: '空白对话',
        bubbles: [{ cls: 'empty', text: '屏幕上还没有聊天消息' }],
        promptTag: '未发送',
        promptHtml: '<span class="p-muted">还没有提问，本地模型已就绪等待输入。</span>',
        objTag: 'App 运行中',
        dbText: '聊天记录本（0 条）',
        states: { file: 'lit', db: 'kept', model: 'lit', scratch: '' },
        kvReused: 0, kvFresh: 0,
        compTok: '0 片段', reuseTok: '0 份',
        verdict: '尚未提问', verdictCls: '',
        note: '运行程序从硬盘加载了模型并开了新会话。硬盘原文件只读不动，此时内存里的“对话临时记忆”是空的。'
      },
      {
        phase: '第 2 步 · 第 1 轮发送起名',
        uiTag: '已保存 1 轮',
        bubbles: [
          { cls: 'usr', text: '你：把这份提纲叫作海风' },
          { cls: 'ast', text: '助手：好的，已记作“海风”。' }
        ],
        promptTag: '首次读入 · 18 片段',
        promptHtml:
          '<div><span class="p-tag">系统</span>你是离线助手…</div>' +
          '<div><span class="p-tag">用户</span>把这份提纲叫作<span class="p-hit">海风</span></div>',
        objTag: '两处都有留存',
        dbText: '聊天记录本（已记“海风”）',
        states: { file: 'kept', db: 'lit', model: 'lit', scratch: 'lit' },
        kvReused: 0, kvFresh: 18,
        compTok: '18 片段', reuseTok: '0 份（首轮新建）',
        verdict: '已记作“海风”', verdictCls: 'ok',
        note: '第一轮结束后，“海风”同时落在两处：纯文字存进了硬盘聊天记录本，算好的前文笔记留在了内存的 18 份临时记忆里。'
      },
      {
        phase: '第 3 步 · 同会话直接追问（沿用临时记忆）',
        uiTag: '连续对话',
        bubbles: [
          { cls: 'usr', text: '你：把这份提纲叫作海风 → 助手：已记作“海风”。' },
          { cls: 'usr', text: '你：刚才起的名字是什么？' },
          { cls: 'ast', text: '助手：刚才起的名字是“海风”。' }
        ],
        promptTag: '只追加新问题 · 11 片段',
        promptHtml:
          '<div class="p-muted">（直接沿用内存里的前 18 份临时记忆，不用重算前文）</div>' +
          '<div><span class="p-tag">用户</span>刚才起的名字是什么？</div>',
        objTag: '命中临时记忆',
        dbText: '聊天记录本（已存 2 轮）',
        states: { file: 'kept', db: 'kept', model: 'lit', scratch: 'lit' },
        kvReused: 18, kvFresh: 11,
        compTok: '11 片段', reuseTok: '18 份 ✓',
        verdict: '✓ 秒答“海风”', verdictCls: 'ok',
        note: '在同一个对话里直接追问，引擎接着前 18 份临时记忆往后算，只需处理新加的 11 个片段，很快答出“海风”。'
      },
      {
        phase: '第 4 步 · 清空临时记忆 + 翻旧记录重算',
        uiTag: '屏幕气泡还在',
        bubbles: [
          { cls: 'usr', text: '你：把这份提纲叫作海风（旧记录还在硬盘）' },
          { cls: 'usr', text: '你：刚才起的名字是什么？' },
          { cls: 'ast', text: '助手：是“海风”。（等了一会儿才出字）' }
        ],
        promptTag: '重拼全部历史 · 29 片段',
        promptHtml:
          '<div><span class="p-tag">旧历史</span>把这份提纲叫作<span class="p-hit">海风</span> → 好的…</div>' +
          '<div><span class="p-tag">新问题</span>刚才起的名字是什么？ → <strong>整段从头重算</strong></div>',
        objTag: '清零后重新建立',
        dbText: '聊天记录本（读出重拼）',
        states: { file: 'kept', db: 'lit', model: 'lit', scratch: 'lit' },
        kvReused: 0, kvFresh: 29,
        compTok: '29 片段（全重算）', reuseTok: '0 份（已清空）',
        verdict: '✓ 靠重放答出', verdictCls: 'warn',
        note: '清空临时记忆不会删聊天记录。只要 App 从硬盘读出第 1 轮文字重新拼进去，模型仍能答出“海风”，代价是前文全部重算一遍。'
      },
      {
        phase: '第 5 步 · 反例：屏幕留着气泡，但新请求没带历史',
        uiTag: '气泡在 ≠ 有记忆',
        bubbles: [
          { cls: 'usr', text: '屏幕仍画着旧气泡：把这份提纲叫作海风' },
          { cls: 'usr', text: '你：刚才起的名字是什么？' },
          { cls: 'err', text: '助手：抱歉，你还没有告诉我名字。' }
        ],
        promptTag: '只送了新问题 · 11 片段',
        promptHtml:
          '<div><span class="p-tag">系统</span>你是离线助手…</div>' +
          '<div><span class="p-tag">用户</span>刚才起的名字是什么？ <span class="p-miss">（没带“海风”且记忆已空）</span></div>',
        objTag: '空白记忆',
        dbText: '聊天记录本（没有读出）',
        states: { file: 'kept', db: 'kept', model: 'lit', scratch: 'lit' },
        kvReused: 0, kvFresh: 11,
        compTok: '11 片段', reuseTok: '0 份',
        verdict: '✗ 答不出来', verdictCls: 'bad',
        note: '最容易误判的场景：屏幕上明明看得到“海风”气泡，但既没有临时记忆又没把旧文字重新送进去，模型根本看不到“海风”。'
      },
      {
        phase: '第 6 步 · 强行停止 App 或被手机系统回收',
        uiTag: 'App 已关闭',
        bubbles: [{ cls: 'empty', text: 'App 被彻底关闭，内存全部释放' }],
        promptTag: '未在运行',
        promptHtml: '<span class="p-muted">App 已经退出，内存里加载的模型和临时记忆全部清零。</span>',
        objTag: '内存全部清空',
        dbText: '聊天记录本（硬盘完好）',
        states: { file: 'kept', db: 'kept', model: 'dead', scratch: 'dead' },
        kvReused: 0, kvFresh: 0,
        compTok: '0 片段', reuseTok: '0 份（已清空）',
        verdict: '已退出运行', verdictCls: 'bad',
        note: '强行停止或后台内存吃紧被系统关闭后，内存里的模型和临时记忆瞬间归零；只有硬盘里的模型文件和聊天记录本完好无损。'
      },
      {
        phase: '第 7 步 · 重开 App：旧气泡秒出现，但记忆是空的',
        uiTag: '读硬盘秒画气泡',
        bubbles: [
          { cls: 'usr', text: '从硬盘秒画回：把这份提纲叫作海风' },
          { cls: 'ast', text: '从硬盘秒画回：好的，已记作“海风”。' }
        ],
        promptTag: '新启动 · 待发下一问',
        promptHtml:
          '<div>接下来追问的结果完全取决于 App 怎么拼输入：</div>' +
          '<div>• 不带旧文字 → <span class="p-miss">答不出来（同第 5 步）</span></div>' +
          '<div>• 重拼旧文字 → <span class="p-hit">等几秒重算后答对（同第 4 步）</span></div>',
        objTag: '全新空白记忆',
        dbText: '聊天记录本（已画到屏幕）',
        states: { file: 'lit', db: 'lit', model: 'lit', scratch: '' },
        kvReused: 0, kvFresh: 0,
        compTok: '看是否重放', reuseTok: '0 份（全新空白）',
        verdict: '气泡恢复 ≠ 记忆恢复', verdictCls: 'warn',
        note: '重开 App 时旧对话一秒回到屏幕，仅仅是因为界面读了硬盘里的纯文字；内存里的临时记忆其实是全空的。'
      }
    ];

    const jumpBtns = all('.st-jumps button', stRoot);
    const nodeEls = all('[data-node]', stRoot);

    function renderStep(n) {
      const s = STEPS[n - 1];
      $('stPhase').textContent = s.phase;
      $('stUiTag').textContent = s.uiTag;
      $('stPromptTag').textContent = s.promptTag;
      $('stObjTag').textContent = s.objTag;
      $('stDbCell').textContent = s.dbText;

      $('stBubbles').innerHTML = s.bubbles
        .map(b => '<div class="st-bub ' + b.cls + '">' + b.text + '</div>')
        .join('');
      $('stPrompt').innerHTML = s.promptHtml;

      nodeEls.forEach(el => {
        el.className = s.states[el.dataset.node] || '';
      });

      const totalKv = s.kvReused + s.kvFresh;
      $('stKvReused').style.width = (s.kvReused / MAX_KV * 100).toFixed(1) + '%';
      $('stKvFresh').style.width = (s.kvFresh / MAX_KV * 100).toFixed(1) + '%';
      $('stKvOut').textContent = totalKv + ' / ' + MAX_KV + ' 份';

      $('stCompTok').textContent = s.compTok;
      $('stReuseTok').textContent = s.reuseTok;
      $('stVerdict').textContent = s.verdict;
      $('stVerdictBox').className = 'st-metric st-verdict' + (s.verdictCls ? ' ' + s.verdictCls : '');
      $('stNote').textContent = s.note;

      jumpBtns.forEach(btn => {
        btn.setAttribute('aria-pressed', String(Number(btn.dataset.jump) === n));
      });
    }

    const stepper = bindStepper({
      root: stRoot,
      count: STEPS.length,
      start: 1,
      intervalMs: 3600,
      onStep: renderStep
    });
    jumpBtns.forEach(btn => {
      btn.onclick = () => stepper.move(Number(btn.dataset.jump));
    });
  }

  /* ========================================================================
     2. Device Three-Ledger Feasibility Sandbox (Disk + Peak RAM + Transfer)
     ======================================================================== */
  const dfRoot = $('widget-device-feasibility');
  if (dfRoot) {
    const TIERS = {
      '6':  { label: '6 GB 机',  safeMB: 1500, bw: 20 },
      '8':  { label: '8 GB 机',  safeMB: 2800, bw: 30 },
      '12': { label: '12 GB 机', safeMB: 4500, bw: 60 }
    };
    const PRESETS = {
      ocr:     { mode: 'special', kind: '一次性算完（拍图识字）', weightMB: 25,  kvMB: 0,   extraMB: 200,  realNote: '常见拍图识字小模型约 15–40 MB，单张图几十毫秒完成' },
      asr:     { mode: 'special', kind: '边录边算（离线语音转文字）', weightMB: 180, kvMB: 0,   extraMB: 300,  realNote: '常见离线语音转文字模型约 100–250 MB，说话同时出字' },
      '1.5b4': { mode: 'slm', params: '1.5', bits: '4', kvMB: 200, extraMB: 600 },
      '3b4':   { mode: 'slm', params: '3',   bits: '4', kvMB: 400, extraMB: 900 },
      '3b8':   { mode: 'slm', params: '3',   bits: '8', kvMB: 400, extraMB: 900 },
      '7b4':   { mode: 'slm', params: '7',   bits: '4', kvMB: 500, extraMB: 1100 }
    };

    const presetBtns = all('.df-presets button', dfRoot);
    const tierBtns = all('.df-tiers button', dfRoot);
    const paramsEl = $('dfParams');
    const bitsEl = $('dfBits');
    const kvEl = $('dfKv');
    const extraEl = $('dfExtra');
    const camEl = $('dfCam');
    const asrEl = $('dfAsr');

    let activeTier = '8';
    let activePreset = '3b4';
    let activeSpecialKey = null;

    const fmtGB = mb => (mb / 1000).toFixed(2) + ' GB';
    const fmtSize = mb => (mb < 500 ? mb + ' MB' : fmtGB(mb));

    function updatePresetButtons() {
      presetBtns.forEach(btn => {
        btn.setAttribute('aria-pressed', String(btn.dataset.preset === activePreset));
      });
    }

    function compute() {
      const tier = TIERS[activeTier];
      const specialPreset = activeSpecialKey ? PRESETS[activeSpecialKey] : null;
      const isSpecial = Boolean(specialPreset);

      paramsEl.disabled = isSpecial;
      bitsEl.disabled = isSpecial;
      kvEl.disabled = isSpecial;

      const isAsrSelf = activeSpecialKey === 'asr';
      asrEl.disabled = isAsrSelf;
      if (isAsrSelf && asrEl.checked) asrEl.checked = false;

      const weightMB = isSpecial
        ? specialPreset.weightMB
        : Math.round(Number(paramsEl.value) * Number(bitsEl.value) * 1000 / 8);
      const kvMB = isSpecial ? 0 : Number(kvEl.value) * 100;
      const extraMB = Number(extraEl.value) * 100;
      const overlayMB = (camEl.checked ? 100 : 0) + (!isAsrSelf && asrEl.checked ? 200 : 0);
      const peakMB = weightMB + kvMB + extraMB + overlayMB;

      $('dfKvOut').textContent = fmtGB(kvMB);
      $('dfExtraOut').textContent = fmtGB(extraMB);
      paintRange(kvEl);
      paintRange(extraEl);

      const peakOrLimitGB = Math.max(peakMB, tier.safeMB) / 1000;
      const scaleMaxGB = Math.max(6, Math.ceil((peakOrLimitGB * 1.25) / 2) * 2);
      const scaleMB = scaleMaxGB * 1000;

      $('dfScaleNote').textContent = '轨道量程：0 – ' + scaleMaxGB.toFixed(1) + ' GB（红线 = ' + tier.label + '安全线 ' + fmtGB(tier.safeMB) + '）';
      dfRoot.style.setProperty('--limit-pct', (tier.safeMB / scaleMB * 100).toFixed(2) + '%');

      const pct = mb => Math.min(100, mb / scaleMB * 100).toFixed(2) + '%';
      $('dfDiskOut').textContent = fmtSize(weightMB);
      $('dfPeakOut').textContent = fmtGB(peakMB);
      $('dfBarDisk').style.width = pct(weightMB);
      $('dfBarW').style.width = pct(weightMB);
      $('dfBarKv').style.width = pct(kvMB);
      $('dfBarEx').style.width = pct(extraMB);
      $('dfBarOv').style.width = pct(overlayMB);

      $('dfCardDisk').textContent = fmtSize(weightMB);
      if (isSpecial) {
        $('dfCardDiskSub').textContent = specialPreset.realNote;
      } else {
        const bits = Number(bitsEl.value);
        if (bits === 4) {
          const low = (weightMB * 1.2 / 1000).toFixed(1);
          const high = (weightMB * 1.38 / 1000).toFixed(1);
          $('dfCardDiskSub').textContent = '按裸体积下界算；实际 4 位下载文件约 ' + low + '–' + high + ' GB，内存会更紧';
        } else {
          $('dfCardDiskSub').textContent = paramsEl.value + 'B × 每数字 ' + (bits / 8) + ' 字节的理想裸体积下界';
        }
      }

      const diffMB = tier.safeMB - peakMB;
      $('dfCardRam').textContent = fmtGB(peakMB) + ' / ' + fmtGB(tier.safeMB);
      const ramBox = $('dfCardRamBox');
      if (diffMB > 300) {
        ramBox.className = 'df-card ok';
        $('dfCardRamSub').textContent = '低于 ' + tier.label + '安全线，余量 +' + fmtGB(diffMB) + '（较稳妥）';
      } else if (diffMB >= 0) {
        ramBox.className = 'df-card warn';
        $('dfCardRamSub').textContent = '贴近 ' + tier.label + '红线（仅余 ' + fmtGB(diffMB) + '），开相机或聊太长易被系统关闭';
      } else {
        ramBox.className = 'df-card bad';
        $('dfCardRamSub').textContent = '超出 ' + tier.label + '安全线 +' + fmtGB(-diffMB) + '（极易闪退或被系统回收！）';
      }

      if (isSpecial) {
        $('dfCardBw').textContent = '不走逐字循环';
        $('dfCardBwSub').textContent = specialPreset.kind + '：无需每写一个字重搬整份模型，受搬运速度制约极小';
      } else {
        const wGB = weightMB / 1000;
        const totalReadGB = (weightMB + kvMB) / 1000;
        const pureMs = (wGB / tier.bw) * 1000;
        const pureTok = tier.bw / wGB;
        const totalMs = (totalReadGB / tier.bw) * 1000;
        const totalTok = tier.bw / totalReadGB;
        $('dfCardBw').textContent = '≤ ' + totalTok.toFixed(1) + ' 个/秒';
        $('dfCardBwSub').textContent =
          '每步搬 ' + totalReadGB.toFixed(2) + ' GB ÷ ' + tier.bw + ' GB/秒 = ' + totalMs.toFixed(1) +
          ' 毫秒（仅搬模型约 ' + pureMs.toFixed(1) + ' 毫秒 / ' + pureTok.toFixed(1) + ' 个/秒）';
      }
    }

    function applyPreset(key) {
      const p = PRESETS[key];
      if (!p) return;
      activePreset = key;
      activeSpecialKey = p.mode === 'special' ? key : null;
      if (p.mode === 'slm') {
        paramsEl.value = p.params;
        bitsEl.value = p.bits;
      }
      kvEl.value = String(Math.round(p.kvMB / 100));
      extraEl.value = String(Math.round(p.extraMB / 100));
      updatePresetButtons();
      compute();
    }

    presetBtns.forEach(btn => { btn.onclick = () => applyPreset(btn.dataset.preset); });
    tierBtns.forEach(btn => {
      btn.onclick = () => {
        activeTier = btn.dataset.tier;
        tierBtns.forEach(b => b.setAttribute('aria-pressed', String(b === btn)));
        compute();
      };
    });
    [paramsEl, bitsEl, kvEl].forEach(el => {
      el.oninput = () => {
        activePreset = null;
        activeSpecialKey = null;
        updatePresetButtons();
        compute();
      };
    });
    extraEl.oninput = () => {
      if (!activeSpecialKey) {
        activePreset = null;
        updatePresetButtons();
      }
      compute();
    };
    [camEl, asrEl].forEach(el => { el.onchange = compute; });
    $('dfReset').onclick = () => {
      activeTier = '8';
      tierBtns.forEach(b => b.setAttribute('aria-pressed', String(b.dataset.tier === '8')));
      camEl.checked = false;
      asrEl.checked = false;
      applyPreset('3b4');
    };

    applyPreset('3b4');
  }
})();
