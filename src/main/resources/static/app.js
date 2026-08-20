(() => {
  'use strict';

  // API 差异只在此处适配；视图层只使用 normalizeSession / normalizeReview 的稳定结构。
  const API = {
    base: '/api/interviews',
    active: '/api/interviews/active',
    session: id => `/api/interviews/${encodeURIComponent(id)}`,
    start: id => `/api/interviews/${encodeURIComponent(id)}/start`,
    answer: id => `/api/interviews/${encodeURIComponent(id)}/answers`,
    skip: id => `/api/interviews/${encodeURIComponent(id)}/skips`,
    retryPreparation: id => `/api/interviews/${encodeURIComponent(id)}/retries/preparation`,
    retryTurn: id => `/api/interviews/${encodeURIComponent(id)}/retries/turn`,
    terminate: id => `/api/interviews/${encodeURIComponent(id)}/terminate`,
    review: id => `/api/interviews/${encodeURIComponent(id)}/review`,
    remove: id => `/api/interviews/${encodeURIComponent(id)}`
  };
  const STORE = { session: 'interview-agent.session-id', intents: 'interview-agent.pending-intents' };
  const TERMINAL = new Set(['COMPLETED', 'TERMINATED', 'FAILED', 'REVIEW']);
  const PREPARING = new Set(['PREPARING', 'PROCESSING', 'CREATED', 'PREPARATION_FAILED']);
  const READY = new Set(['READY', 'PREPARED', 'READY_TO_START', 'WAITING_TO_START']);
  const state = { session: null, busy: false, slowTimer: null, pollTimer: null, pendingConfirm: null };

  const $ = id => document.getElementById(id);
  const views = ['boot-view', 'prepare-view', 'ready-view', 'interview-view', 'failure-view', 'review-view'];
  const els = Object.fromEntries([...views, 'loading-view', 'slow-copy', 'loading-title', 'loading-copy',
    'prepare-form', 'prepare-error', 'ready-error', 'interview-error', 'failure-error', 'review-error',
    'resume-file', 'resume-text', 'jd-text', 'file-name', 'question-title', 'question-count',
    'topic-progress', 'answer-form', 'answer-text', 'review-summary', 'review-stats', 'review-topics',
    'failure-copy', 'confirm-dialog', 'confirm-title', 'confirm-copy', 'confirm-action', 'announcer'
  ].map(id => [id, $(id)]));

  function first(...values) { return values.find(value => value !== undefined && value !== null); }
  function normalizeSession(raw) {
    const source = raw?.data ?? raw?.interview ?? raw?.session ?? raw ?? {};
    const current = first(source.currentQuestion, source.question, source.current?.question, null);
    const failure = first(source.failure, source.lastFailure, source.error, null);
    const phase = String(first(source.phase, source.status, source.state, 'PREPARING')).toUpperCase();
    return {
      id: String(first(source.sessionId, source.interviewId, source.id, '')),
      version: Number(first(source.sessionVersion, source.version, source.revision, 0)),
      phase,
      terminal: Boolean(first(source.terminal, source.isTerminal, TERMINAL.has(phase))),
      totalQuestions: Number(first(source.totalQuestionCount, source.questionCount, source.progress?.questionCount, 0)),
      currentQuestion: current ? {
        id: String(first(current.questionId, current.id, '')),
        text: String(first(current.questionText, current.text, current.content, ''))
      } : null,
      topicCurrent: Number(first(source.currentTopicNumber, source.topicIndex,
        source.progress?.currentTopic, 0)),
      topicTotal: Number(first(source.totalTopicCount, source.topicCount, source.progress?.totalTopics, 5)),
      failure: failure ? {
        stage: String(first(failure.stage, failure.step, 'turn')).toLowerCase(),
        retryable: first(failure.retryable, true) !== false,
        workId: String(first(failure.workId, failure.operationId, failure.id, ''))
      } : null
    };
  }
  function normalizeReview(raw) {
    const source = raw?.data ?? raw ?? {};
    const review = source.review ?? source;
    return {
      endReason: String(first(source.endReason, review.endReason, 'COMPLETED')),
      summary: String(first(review.endSummary, review.summary, '感谢你完成本场模拟面试。')),
      durationSeconds: Number(first(review.durationSeconds, review.duration, 0)),
      topicCount: Number(first(review.coveredTopicCount, review.topicCount, review.topics?.length, 0)),
      mainCount: Number(first(review.mainQuestionCount, review.mainQuestions, 0)),
      followUpCount: Number(first(review.followUpQuestionCount, review.followUpQuestions, 0)),
      topics: (review.topics ?? []).map((topic, index) => ({
        title: String(first(topic.title, topic.name, `主题 ${index + 1}`)),
        result: String(first(topic.result, topic.status, 'UNASSESSED')),
        reviewPoints: (topic.reviewPoints ?? []).map(String),
        questions: (topic.questions ?? []).map(q => ({
          question: String(first(q.question, q.questionText, q.text, q.content, '')),
          answer: q.skipped ? '已跳过' : String(first(q.answer, q.answerText, ''))
        })).filter(item => item.question)
      }))
    };
  }

  function intentStore() { try { return JSON.parse(localStorage.getItem(STORE.intents)) ?? {}; } catch { return {}; } }
  function intent(scope) {
    const intents = intentStore();
    if (!intents[scope]) {
      intents[scope] = crypto.randomUUID ? crypto.randomUUID() : `${Date.now()}-${Math.random().toString(16).slice(2)}`;
      localStorage.setItem(STORE.intents, JSON.stringify(intents));
    }
    return intents[scope];
  }
  function clearIntent(scope) {
    const intents = intentStore();
    delete intents[scope];
    localStorage.setItem(STORE.intents, JSON.stringify(intents));
  }
  function announce(message) { els.announcer.textContent = ''; requestAnimationFrame(() => { els.announcer.textContent = message; }); }
  function showError(target, message) { target.textContent = message; target.hidden = !message; if (message) target.focus?.(); }
  function friendlyError(error) {
    if (error?.status === 409) return '状态刚刚发生了变化，已重新获取最新进度，请再试一次。';
    if (error?.status === 413) return '文件过大，请上传 10 MB 以内的 PDF。';
    if (error?.status === 415) return '文件格式无法处理，请上传 PDF 或改为粘贴文字。';
    if (error?.status >= 500) return '服务暂时没有完成处理，面试进度不会丢失，请稍后重试。';
    if (error?.status >= 400) return error.message || '提交内容无法处理，请检查后再试。';
    return '暂时无法连接服务。请检查网络后重试，面试进度不会丢失。';
  }
  async function request(url, options = {}) {
    const headers = new Headers(options.headers || {});
    if (options.json !== undefined) headers.set('Content-Type', 'application/json');
    if (options.idempotencyKey) headers.set('Idempotency-Key', options.idempotencyKey);
    let response;
    try { response = await fetch(url, { ...options, headers, body: options.json !== undefined ? JSON.stringify(options.json) : options.body }); }
    catch (cause) { throw Object.assign(new Error('网络连接失败'), { cause }); }
    const type = response.headers.get('content-type') || '';
    const payload = type.includes('json') ? await response.json().catch(() => ({})) : await response.text().catch(() => '');
    if (!response.ok) {
      const message = payload?.message || payload?.detail || payload?.error?.message || '';
      throw Object.assign(new Error(message), { status: response.status, payload });
    }
    return payload;
  }
  function setBusy(busy, title = '正在处理', copy = '请稍候，不要重复提交。') {
    state.busy = busy;
    document.querySelectorAll('button, textarea, input').forEach(control => { if (!control.closest('dialog')) control.disabled = busy; });
    els['loading-view'].hidden = !busy;
    els['loading-title'].textContent = title;
    els['loading-copy'].textContent = copy;
    els['slow-copy'].hidden = true;
    clearTimeout(state.slowTimer);
    if (busy) state.slowTimer = setTimeout(() => { els['slow-copy'].hidden = false; announce('处理时间比平时稍长'); }, 10000);
  }
  async function runBusy(action, options = {}) {
    if (state.busy) return;
    setBusy(true, options.title, options.copy);
    try { return await action(); }
    finally { setBusy(false); }
  }

  function setStep(step) {
    document.querySelectorAll('.steps li').forEach(item => {
      const active = item.dataset.step === step;
      item.classList.toggle('active', active);
      if (active) item.setAttribute('aria-current', 'step'); else item.removeAttribute('aria-current');
    });
  }
  function show(view, step) {
    views.forEach(id => { els[id].hidden = id !== view; });
    setStep(step);
    window.scrollTo({ top: 0, behavior: 'auto' });
  }
  function saveSession(session) {
    state.session = session;
    if (session?.id) localStorage.setItem(STORE.session, session.id);
  }
  function renderSession(session) {
    clearTimeout(state.pollTimer);
    saveSession(session);
    if (session.terminal) return loadReview();
    if (session.failure) {
      els['failure-copy'].textContent = session.failure.stage.includes('prepar')
        ? '简历处理尚未完成，已成功接收的输入仍然保留。'
        : '当前回答没有推进面试，可以安全重试本轮处理。';
      $('retry-button').hidden = !session.failure.retryable;
      show('failure-view', session.failure.stage.includes('prepar') ? 'prepare' : 'interview');
      return;
    }
    if (PREPARING.has(session.phase)) {
      $('boot-title').textContent = '正在准备你的面试';
      els['boot-view'].querySelector('.muted').textContent = '正在处理简历并生成面试计划，刷新页面也不会丢失进度。';
      show('boot-view', 'prepare');
      scheduleRefresh();
      return;
    }
    if (session.phase === 'PROCESSING_TURN') {
      $('boot-title').textContent = '正在分析上一轮回答';
      els['boot-view'].querySelector('.muted').textContent = '面试官正在准备下一步问题，你可以稍后回来恢复进度。';
      show('boot-view', 'interview');
      scheduleRefresh();
      return;
    }
    if (READY.has(session.phase)) { show('ready-view', 'prepare'); return; }
    if (session.currentQuestion) {
      els['question-title'].textContent = session.currentQuestion.text;
      els['question-count'].textContent = session.totalQuestions ? `第 ${session.totalQuestions} 题` : '';
      els['topic-progress'].textContent = session.topicCurrent
        ? `第 ${session.topicCurrent} 个主题，共 ${session.topicTotal || 5} 个主题`
        : '面试进行中';
      els['answer-text'].value = '';
      updateCount(els['answer-text'], $('answer-count'));
      show('interview-view', 'interview');
      return;
    }
    show('ready-view', 'prepare');
  }
  async function refreshSession() {
    if (!state.session?.id) return restore();
    const raw = await request(API.session(state.session.id));
    renderSession(normalizeSession(raw));
  }
  function scheduleRefresh() {
    clearTimeout(state.pollTimer);
    state.pollTimer = setTimeout(async () => {
      try { await refreshSession(); }
      catch { scheduleRefresh(); }
    }, 2000);
  }
  async function restore() {
    show('boot-view', 'prepare');
    try {
      const raw = await request(API.active);
      const session = normalizeSession(raw);
      if (session.id) return renderSession(session);
    } catch (error) {
      if (error.status && error.status !== 404 && error.status !== 204) {
        const stored = localStorage.getItem(STORE.session);
        if (stored) {
          try { return renderSession(normalizeSession(await request(API.session(stored)))); } catch { /* show fresh start */ }
        }
      }
    }
    localStorage.removeItem(STORE.session);
    state.session = null;
    show('prepare-view', 'prepare');
  }

  async function createInterview(event) {
    event.preventDefault();
    showError(els['prepare-error'], '');
    const file = els['resume-file'].files[0];
    const text = els['resume-text'].value.trim();
    if (!file && !text) { showError(els['prepare-error'], '请上传 PDF 简历或粘贴简历文字。'); els['resume-file'].focus(); return; }
    if (file && file.size > 5 * 1024 * 1024) { showError(els['prepare-error'], 'PDF 文件不能超过 5 MiB。'); els['resume-file'].focus(); return; }
    if (file && text) { showError(els['prepare-error'], '上传 PDF 和粘贴文字请选择一种方式。'); els['resume-file'].focus(); return; }
    if (file && file.type && file.type !== 'application/pdf') { showError(els['prepare-error'], '请选择 PDF 格式的简历。'); els['resume-file'].focus(); return; }
    const form = new FormData();
    if (file) form.append('resumeFile', file);
    if (text) form.append('resumeText', text);
    const jd = els['jd-text'].value.trim();
    if (jd) form.append('jdText', jd);
    const scope = 'create';
    try {
      await runBusy(async () => {
        const raw = await request(API.base, { method: 'POST', body: form, idempotencyKey: intent(scope) });
        clearIntent(scope);
        renderSession(normalizeSession(raw));
      }, { title: '正在准备面试', copy: '正在处理简历并生成面试计划。' });
    } catch (error) { showError(els['prepare-error'], friendlyError(error)); }
  }
  async function command(name, url, body, loading, errorTarget = els['interview-error']) {
    showError(errorTarget, '');
    const scope = `${state.session.id}:${name}`;
    try {
      await runBusy(async () => {
        const raw = await request(url, { method: 'POST', json: body, idempotencyKey: intent(scope) });
        clearIntent(scope);
        renderSession(normalizeSession(raw));
      }, loading);
    } catch (error) {
      if (error.status === 409) { try { await refreshSession(); } catch { /* retain original message */ } }
      showError(errorTarget, friendlyError(error));
    }
  }
  function versionBody(extra = {}) { return { expectedSessionVersion: state.session.version, ...extra }; }
  async function startInterview() {
    await command('start', API.start(state.session.id), versionBody(), { title: '正在生成第一题', copy: '面试即将开始。' }, els['ready-error']);
  }
  async function submitAnswer(event) {
    event.preventDefault();
    const answer = els['answer-text'].value.trim();
    if (!answer) { showError(els['interview-error'], '回答不能为空；如果暂时不会，可以选择跳过。'); els['answer-text'].focus(); return; }
    const qid = state.session.currentQuestion.id;
    const answerId = intent(`${state.session.id}:answer-id:${qid}`);
    await command(`answer:${qid}`, API.answer(state.session.id), versionBody({ questionId: qid, answerId, answerText: answer }),
      { title: '正在分析回答', copy: '面试官正在准备下一步问题。' });
    if (state.session?.currentQuestion?.id !== qid) clearIntent(`${state.session.id}:answer-id:${qid}`);
  }
  async function skipQuestion() {
    const qid = state.session.currentQuestion.id;
    const answerId = intent(`${state.session.id}:skip-id:${qid}`);
    await command(`skip:${qid}`, API.skip(state.session.id), versionBody({ questionId: qid, answerId }),
      { title: '正在跳过本题', copy: '面试官正在准备下一步问题。' });
    if (state.session?.currentQuestion?.id !== qid) clearIntent(`${state.session.id}:skip-id:${qid}`);
  }
  async function retryFailure() {
    const failure = state.session.failure;
    const prep = failure.stage.includes('prepar');
    await command(`retry:${failure.workId}`, prep ? API.retryPreparation(state.session.id) : API.retryTurn(state.session.id),
      versionBody({ workId: failure.workId }), { title: '正在重试', copy: '已保存的面试进度不会重复推进。' }, els['failure-error']);
  }
  function confirmAction(title, copy, actionLabel, action) {
    state.pendingConfirm = action;
    els['confirm-title'].textContent = title;
    els['confirm-copy'].textContent = copy;
    els['confirm-action'].textContent = actionLabel;
    els['confirm-dialog'].showModal();
  }
  async function terminateInterview() {
    confirmAction('结束本场面试？', '结束后不能继续作答，但仍可查看已经形成的简单复盘。', '确认结束', () =>
      command('terminate', API.terminate(state.session.id), versionBody(), { title: '正在结束面试', copy: '正在整理本场复盘。' }));
  }
  async function loadReview() {
    show('boot-view', 'review');
    try {
      const review = normalizeReview(await request(API.review(state.session.id)));
      renderReview(review);
    } catch (error) {
      show('review-view', 'review');
      showError(els['review-error'], friendlyError(error));
    }
  }
  const resultLabels = { MASTERED: '掌握较好', GOOD: '掌握较好', INCOMPLETE: '回答不完整', NEEDS_IMPROVEMENT: '需要加强', WEAK: '需要加强', UNANSWERED: '未回答', UNASSESSED: '无法评估', UNABLE_TO_ASSESS: '无法评估' };
  const reasonLabels = { COMPLETED: '计划完成', TERMINATED: '主动结束', QUESTION_LIMIT_REACHED: '达到题目上限', FAILED: '系统未能继续' };
  function duration(seconds) { const mins = Math.max(0, Math.round(seconds / 60)); return mins < 1 ? '不足 1 分钟' : `${mins} 分钟`; }
  function renderReview(review) {
    els['review-summary'].textContent = review.summary;
    const stats = [
      ['结束原因', reasonLabels[review.endReason] || review.endReason], ['面试时长', duration(review.durationSeconds)],
      ['覆盖主题', `${review.topicCount} 个`], ['问题构成', `${review.mainCount} 主问 · ${review.followUpCount} 追问`]
    ];
    els['review-stats'].replaceChildren(...stats.map(([label, value]) => {
      const box = document.createElement('div'); box.className = 'stat';
      const dt = document.createElement('dt'); dt.textContent = label;
      const dd = document.createElement('dd'); dd.textContent = value;
      box.append(dt, dd); return box;
    }));
    els['review-topics'].replaceChildren(...review.topics.map(topic => {
      const details = document.createElement('details'); details.className = 'topic-card';
      const summary = document.createElement('summary');
      const title = document.createElement('span'); title.textContent = topic.title;
      const result = document.createElement('span'); result.className = 'topic-result'; result.textContent = resultLabels[topic.result] || topic.result;
      summary.append(title, result); details.append(summary);
      if (topic.reviewPoints.length) {
        const heading = document.createElement('h3'); heading.textContent = '建议复习'; details.append(heading);
        const points = document.createElement('ul'); points.className = 'review-points';
        topic.reviewPoints.forEach(text => { const li = document.createElement('li'); li.textContent = text; points.append(li); });
        details.append(points);
      }
      if (topic.questions.length) {
        const list = document.createElement('ol'); list.className = 'question-list';
        topic.questions.forEach(item => {
          const li = document.createElement('li');
          const question = document.createElement('strong'); question.textContent = item.question;
          const answer = document.createElement('p'); answer.textContent = item.answer || '未形成回答';
          li.append(question, answer); list.append(li);
        });
        details.append(list);
      }
      return details;
    }));
    show('review-view', 'review');
  }
  function deleteInterview() {
    confirmAction('永久删除本场数据？', '简历、问答、复盘和关联记录将一并删除，且无法恢复。', '永久删除', async () => {
      showError(els['review-error'], '');
      try {
        await runBusy(() => request(API.remove(state.session.id), { method: 'DELETE', idempotencyKey: intent(`${state.session.id}:delete`) }),
          { title: '正在删除', copy: '正在清理本场面试数据。' });
        localStorage.removeItem(STORE.session); localStorage.removeItem(STORE.intents); state.session = null;
        els['prepare-form'].reset(); updateAllCounts(); show('prepare-view', 'prepare'); announce('本场面试数据已删除');
      } catch (error) { showError(els['review-error'], friendlyError(error)); }
    });
  }
  function updateCount(input, output) { output.textContent = `${input.value.length} / ${input.maxLength}`; }
  function updateAllCounts() {
    updateCount(els['resume-text'], $('resume-count')); updateCount(els['jd-text'], $('jd-count')); updateCount(els['answer-text'], $('answer-count'));
    els['file-name'].textContent = els['resume-file'].files[0]?.name || '最大 5 MiB，不支持扫描图片';
  }

  els['prepare-form'].addEventListener('submit', createInterview);
  $('start-button').addEventListener('click', startInterview);
  els['answer-form'].addEventListener('submit', submitAnswer);
  $('skip-button').addEventListener('click', () => confirmAction('跳过这道题？', '跳过会作为正式结果记录，提交后不能撤回。', '确认跳过', skipQuestion));
  $('terminate-button').addEventListener('click', terminateInterview);
  $('retry-button').addEventListener('click', retryFailure);
  $('refresh-button').addEventListener('click', () => runBusy(refreshSession, { title: '正在恢复进度', copy: '以后端保存的状态为准。' }).catch(error => showError(els['failure-error'], friendlyError(error))));
  $('delete-button').addEventListener('click', deleteInterview);
  els['confirm-dialog'].addEventListener('close', () => {
    const action = state.pendingConfirm; state.pendingConfirm = null;
    if (els['confirm-dialog'].returnValue === 'confirm' && action) action();
  });
  [els['resume-text'], els['jd-text'], els['answer-text']].forEach(input => input.addEventListener('input', updateAllCounts));
  els['resume-file'].addEventListener('change', updateAllCounts);
  updateAllCounts();
  restore();
})();
