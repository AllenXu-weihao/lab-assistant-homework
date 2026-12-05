const TOKEN_KEY = 'lab.token';

const state = {
  user: null,
  reservations: [],
  drafts: [],
  sessionId: null,
  welcomed: false
};

const $ = (id) => document.getElementById(id);

const ROLE_LABEL = { STUDENT: '学生', ADMIN: '管理员', ENGINEER: '组内工程师' };
const TRAINING_LABEL = {
  PASSED: '已培训',
  NOT_PASSED: '未培训',
  NOT_APPLICABLE: '培训不适用'
};
const STATUS_LABEL = {
  CONFIRMED: '已确认',
  CANCELLED: '已取消',
  SUCCEEDED: '已成功',
  FAILED: '已失败',
  SUBMITTED: '已提交'
};
const ACTION_LABEL = {
  CREATE_RESERVATION: '预约草案',
  CANCEL_RESERVATION: '取消草案',
  CREATE_REPAIR: '报修草案',
  SUBMIT_EXPERIMENT_PLAN: '实验方案草案',
  REGISTER_RESULT: '结果说明草案'
};

document.addEventListener('pointerdown', (event) => {
  const button = event.target.closest('button');
  if (!button || button.disabled) return;
  button.classList.add('is-down');
});

document.addEventListener('pointerup', clearPress);
document.addEventListener('pointercancel', clearPress);

function clearPress() {
  document.querySelectorAll('button.is-down').forEach((button) => button.classList.remove('is-down'));
}

$('fill-student').addEventListener('click', () => fillAccount('student01'));
$('fill-admin').addEventListener('click', () => fillAccount('admin01'));
$('login-form').addEventListener('submit', onLogin);
$('logout-btn').addEventListener('click', () => {
  sessionStorage.removeItem(TOKEN_KEY);
  resetWorkspace();
  showLogin('已退出登录。');
});
$('chat-form').addEventListener('submit', onSend);
$('chat-input').addEventListener('keydown', (event) => {
  if (event.key === 'Enter' && !event.shiftKey) {
    event.preventDefault();
    $('chat-form').requestSubmit();
  }
});
$('btn-available').addEventListener('click', checkAvailability);
$('btn-prepare').addEventListener('click', prepareReservation);
$('btn-refresh').addEventListener('click', () => loadReservations(true));
$('repair-form').addEventListener('submit', prepareRepair);
$('plan-form').addEventListener('submit', preparePlan);
$('result-form').addEventListener('submit', prepareResult);
$('record-sync').addEventListener('click', syncRecords);
$('record-load').addEventListener('click', loadRecords);
$('reindex-btn').addEventListener('click', reindexKnowledge);

const slot = nextOpenSlot();
$('slot-hint').textContent = `${slot.date} 14:00–15:00（工作日）`;
$('btn-available').textContent = `查 ${slot.date} 14:00 空位`;
$('btn-prepare').textContent = `准备预约 LAB-A301 ${slot.date} 14:00 1 小时 1 人`;

if (sessionStorage.getItem(TOKEN_KEY)) {
  enterApp();
} else {
  showLogin('');
}

function fillAccount(username) {
  $('username').value = username;
  $('password').value = 'Lab@123456';
  $('login-btn').focus();
}

function showLogin(message) {
  $('app-view').classList.add('is-hidden');
  $('login-view').classList.remove('is-hidden');
  const error = $('login-error');
  if (message) {
    error.hidden = false;
    error.textContent = message;
  } else {
    error.hidden = true;
    error.textContent = '';
  }
}

function showApp() {
  $('login-view').classList.add('is-hidden');
  $('app-view').classList.remove('is-hidden');
  $('chat-input').focus();
}

function resetWorkspace() {
  state.user = null;
  state.reservations = [];
  state.drafts = [];
  state.sessionId = null;
  state.welcomed = false;
  $('chat-log').replaceChildren();
  $('draft-list').replaceChildren();
  $('reservation-list').replaceChildren();
  $('engineer-list').replaceChildren();
  $('engineer-panel').hidden = true;
  $('admin-tools').hidden = true;
  $('reindex-status').textContent = '';
  hideNotice();
}

async function onLogin(event) {
  event.preventDefault();
  const username = $('username').value.trim();
  const password = $('password').value;
  if (!username || !password) {
    showLogin('请填写账号和密码。');
    return;
  }
  await withButton($('login-btn'), '登录中…', async () => {
    let result;
    try {
      result = await api('/api/auth/login', {
        method: 'POST',
        body: { username, password },
        auth: false
      });
    } catch {
      showLogin('无法连接接口。请确认后端已在 8080 端口启动。');
      return;
    }
    const token = pickToken(result.raw) || pickToken(result.data);
    if (!result.ok || failedBusiness(result)) {
      showLogin(formatError(readError(result)));
      return;
    }
    if (!token) {
      showLogin('登录响应里没有 token。');
      return;
    }
    sessionStorage.setItem(TOKEN_KEY, token);
    $('password').value = '';
    await enterApp();
  });
}

async function enterApp() {
  showApp();
  hideNotice();
  let me;
  let mine;
  try {
    [me, mine] = await Promise.all([
      api('/api/auth/me'),
      api('/api/reservations/mine')
    ]);
  } catch {
    showNotice({ code: 'NETWORK', message: '无法连接接口。请确认后端已在 8080 端口启动。' });
    renderUser(null);
    renderReservations();
    welcomeOnce();
    return;
  }
  if (me.status === 401) {
    sessionStorage.removeItem(TOKEN_KEY);
    showLogin('登录已失效，请重新登录。');
    return;
  }
  if (!me.ok || failedBusiness(me)) {
    showNotice(readError(me));
    renderUser(null);
  } else {
    state.user = normalizeUser(me.data);
    renderUser(state.user);
  }
  if (mine.status !== 401) {
    applyReservations(mine, false);
  }
  welcomeOnce();
}

function welcomeOnce() {
  if (state.welcomed) return;
  state.welcomed = true;
  pushMessage('system', '可以直接提问。若对话接口返回 404 或 501，用下面三个按钮查空位、准备预约或刷新列表。');
  renderDrafts();
}

function renderUser(user) {
  if (!user) {
    $('who').textContent = '未识别用户';
    $('training').textContent = '';
    $('admin-tools').hidden = true;
    $('engineer-panel').hidden = true;
    return;
  }
  const role = String(user.role || '').toUpperCase();
  const roleText = ROLE_LABEL[role] || user.role || '';
  $('who').textContent = [user.username || '当前用户', roleText].filter(Boolean).join(' · ');
  const training = String(user.trainingStatus || user.training_status || '').toUpperCase();
  $('training').textContent = TRAINING_LABEL[training] || training;
  $('admin-tools').hidden = !isAdmin(user);
  if (isAdmin(user)) loadDocuments();
  const engineer = role === 'ENGINEER' || role === 'ADMIN';
  $('engineer-panel').hidden = !engineer;
  if (engineer) loadEngineerPlans();
}

function isAdmin(user) {
  const role = String(user?.role || '').toUpperCase();
  if (role.includes('STUDENT')) return false;
  if (role.includes('ADMIN')) return true;
  return String(user?.username || '').toLowerCase() === 'admin01';
}

async function onSend(event) {
  event.preventDefault();
  const message = $('chat-input').value.trim();
  if (!message) return;
  $('chat-input').value = '';
  pushMessage('user', message);
  await withButton($('send-btn'), '发送中…', async () => {
    const body = { message };
    if (state.sessionId) body.sessionId = state.sessionId;
    let result;
    try {
      result = await api('/api/chat', { method: 'POST', body });
    } catch {
      pushMessage('system', '无法连接对话接口。你的这句话已留在记录里，请用下面三个按钮继续。');
      markShortcuts(true);
      return;
    }
    if (result.status === 401) {
      expire();
      return;
    }
    if (result.status === 404 || result.status === 501) {
      markShortcuts(true);
      pushMessage(
        'system',
        `对话接口未接通（HTTP ${result.status}）。这句话已留在记录里。请用下面三个按钮继续：查下一个工作日 14:00 空位、准备预约 LAB-A301、刷新我的预约。`
      );
      return;
    }
    if (!result.ok) {
      pushError(readError(result));
      return;
    }
    markShortcuts(false);
    const data = result.data && typeof result.data === 'object' ? result.data : {};
    if (data.sessionId || data.session_id) state.sessionId = data.sessionId || data.session_id;
    const reply = pickReply(data);
    const citations = pickCitations(data);
    const requestId = data.requestId || data.request_id || '';
    if (reply || citations.length) {
      pushAssistant(reply || '（没有文本回答）', citations, requestId);
    } else if (failedBusiness(result)) {
      pushError(readError(result));
    } else {
      pushMessage('assistant', '接口已返回，没有可展示的文本。');
    }
    if (failedBusiness(result) && reply) pushError(readError(result));
    const draft = pickDraft(result.raw) || pickDraft(data);
    if (draft && draftUsable(result, draft)) {
      addDraft(draft);
      pushMessage('system', '已生成待确认草案，请在中间卡片核对后再点确认。');
    }
  });
}

async function checkAvailability() {
  const when = nextOpenSlot();
  const query = new URLSearchParams({
    date: when.date,
    start: when.start,
    end: when.end,
    participantCount: '1'
  });
  await withButton($('btn-available'), '查询中…', async () => {
    let result;
    try {
      result = await api(`/api/labs/available?${query.toString()}`);
    } catch {
      pushError({ code: 'NETWORK', message: '无法连接空位查询接口。' });
      return;
    }
    if (result.status === 401) {
      expire();
      return;
    }
    if (!result.ok || (failedBusiness(result) && asList(result.data).length === 0)) {
      pushError(readError(result));
      return;
    }
    pushLabs(when, asList(result.data));
  });
}

async function prepareReservation() {
  const when = nextOpenSlot();
  await withButton($('btn-prepare'), '准备中…', async () => {
    let result;
    try {
      result = await api('/api/actions/reservations', {
        method: 'POST',
        body: {
          labCode: 'LAB-A301',
          date: when.date,
          start: when.start,
          end: when.end,
          participantCount: 1
        }
      });
    } catch {
      pushError({ code: 'NETWORK', message: '无法连接准备预约接口。' });
      return;
    }
    if (result.status === 401) {
      expire();
      return;
    }
    const draft = pickDraft(result.raw) || pickDraft(result.data);
    if (!result.ok || !draft || !draftUsable(result, draft)) {
      pushError(readError(result));
      return;
    }
    addDraft(draft);
    pushMessage('system', `已准备 ${when.date} 14:00–15:00、LAB-A301、1 人的草案。请在中间卡片确认，确认前不会写入预约。`);
  });
}

async function loadReservations(announce) {
  await withButton($('btn-refresh'), '刷新中…', async () => {
    let result;
    try {
      result = await api('/api/reservations/mine');
    } catch {
      showNotice({ code: 'NETWORK', message: '无法刷新预约列表。' });
      return;
    }
    if (result.status === 401) {
      expire();
      return;
    }
    applyReservations(result, announce);
  });
}

function applyReservations(result, announce) {
  if (!result.ok || (failedBusiness(result) && asList(result.data).length === 0 && !hasReservation(result.data))) {
    showNotice(readError(result));
    return;
  }
  hideNotice();
  state.reservations = reservationList(result.data);
  renderReservations();
  if (announce) {
    pushMessage('system', `已刷新我的预约，当前 ${state.reservations.length} 条。`);
  }
}

async function confirmDraft(actionId) {
  const card = state.drafts.find((item) => item.id === actionId);
  if (!card || card.phase === 'confirming') return;
  card.phase = 'confirming';
  card.error = null;
  renderDrafts();
  let result;
  try {
    result = await api(`/api/actions/${encodeURIComponent(actionId)}/confirm`, { method: 'POST' });
  } catch {
    card.phase = 'error';
    card.error = { code: 'NETWORK', message: '无法连接确认接口。' };
    renderDrafts();
    return;
  }
  if (result.status === 401) {
    expire();
    return;
  }
  if (!confirmSucceeded(result)) {
    card.phase = 'error';
    card.error = readError(result);
    renderDrafts();
    showNotice(card.error);
    return;
  }
  card.phase = 'done';
  card.result = result.data && typeof result.data === 'object' ? result.data : result.raw;
  renderDrafts();
  hideNotice();
  await loadReservations(false);
}

async function reindexKnowledge() {
  const status = $('reindex-status');
  status.textContent = '';
  await withButton($('reindex-btn'), '重建中…', async () => {
    let result;
    try {
      result = await api('/api/admin/knowledge/reindex', { method: 'POST' });
    } catch {
      status.textContent = 'NETWORK　无法连接重建接口。';
      return;
    }
    if (result.status === 401) {
      expire();
      return;
    }
    if (!result.ok || failedBusiness(result)) {
      const error = readError(result);
      status.textContent = formatError(error);
      return;
    }
    status.textContent = formatReindex(result.data ?? result.raw);
    await loadDocuments();
  });
}

async function loadDocuments() {
  const node = $('doc-list');
  if (!node) return;
  let result;
  try {
    result = await api('/api/admin/knowledge/documents');
  } catch {
    node.textContent = '';
    return;
  }
  const rows = Array.isArray(result.data) ? result.data : [];
  node.textContent = rows.map((row) => {
    const code = row.docCode || row.doc_code || '';
    const version = row.version || '';
    const status = row.publishStatus || row.publish_status || '';
    const index = row.indexStatus || row.index_status || '';
    const count = row.chunkCount ?? row.chunk_count ?? 0;
    return `${code} ${version} ${status}/${index} ${count}块`;
  }).join('；');
}

async function prepareCancel(reservationNo) {
  let result;
  try {
    result = await api('/api/actions/cancellations', { method: 'POST', body: { reservationNo } });
  } catch {
    pushMessage('system', '取消草案没有送到服务器。');
    return;
  }
  if (result.status === 401) {
    expire();
    return;
  }
  const draft = result.data && typeof result.data === 'object' ? result.data : null;
  if (!result.ok || !draft || !draft.actionId) {
    pushError(readError(result));
    return;
  }
  addDraft(draft);
  pushMessage('system', '已生成取消草案，请在中间卡片核对预约编号后再确认。');
}

async function prepareRepair(event) {
  event.preventDefault();
  const labCode = $('repair-lab').value;
  const description = $('repair-text').value.trim();
  if (!description) {
    pushMessage('system', '请先写故障现象。');
    return;
  }
  await withButton($('repair-btn'), '准备中…', async () => {
    let result;
    try {
      result = await api('/api/actions/repairs', { method: 'POST', body: { labCode, description } });
    } catch {
      pushMessage('system', '报修草案没有送到服务器。');
      return;
    }
    if (result.status === 401) {
      expire();
      return;
    }
    const draft = result.data && typeof result.data === 'object' ? result.data : null;
    if (!result.ok || !draft || !draft.actionId) {
      pushError(readError(result));
      return;
    }
    addDraft(draft);
    pushMessage('system', '已生成报修草案。确认前不会提交工单。');
  });
}

function addDraft(draft) {
  const id = String(pick(draft, ['actionId', 'action_id']));
  const existing = state.drafts.find((item) => item.id === id);
  if (existing) {
    existing.raw = draft;
    existing.phase = 'pending';
    existing.error = null;
    existing.result = null;
  } else {
    state.drafts.unshift({ id, raw: draft, phase: 'pending', error: null, result: null });
  }
  renderDrafts();
}

function renderDrafts() {
  const list = $('draft-list');
  $('draft-count').textContent = String(state.drafts.length);
  list.replaceChildren();
  if (!state.drafts.length) {
    list.append(el('p', { class: 'empty' }, '还没有草案。准备预约成功后，实验室、时间和人数会显示在这里。'));
    return;
  }
  for (const card of state.drafts) {
    list.append(renderDraft(card));
  }
}

function renderDraft(card) {
  const draft = card.raw || {};
  const type = String(pick(draft, ['actionType', 'action_type']) || '');
  const labCode = pick(draft, ['labCode', 'labId', 'lab_code', 'lab_id']);
  const labName = pick(draft, ['labName', 'name', 'lab_name']);
  const lab = [labCode, labName].filter(Boolean).join(' ') || '—';
  const box = el('article', { class: 'draft' },
    el('strong', null, ACTION_LABEL[type] || '待确认动作'),
    kv([
      ['实验室', lab],
      ['开始', formatTime(pick(draft, ['start', 'startTime', 'start_time']))],
      ['结束', formatTime(pick(draft, ['end', 'endTime', 'end_time']))],
      ['人数', peopleText(pick(draft, ['participantCount', 'participant_count', 'people']))],
      ['失效时间', formatTime(pick(draft, ['expiresAt', 'expires_at']))]
    ])
  );
  const reservationNo = pick(draft, ['reservationNo', 'reservation_no']);
  const note = pick(draft, ['limits', 'note', 'notes', 'constraint', 'summary', 'description', 'message']);
  if (reservationNo) box.append(kv([['预约编号', reservationNo]]));
  if (note && note !== draft.message) box.append(kv([['说明', note]]));
  else if (note && card.phase === 'pending' && !isOkCode(note)) box.append(kv([['说明', note]]));
  box.append(el('p', { class: 'mono' }, `actionId ${card.id || '—'}`));
  if (card.phase === 'done') {
    const result = card.result || {};
    const businessNo = pick(result, ['businessNo', 'business_no', 'reservationNo', 'reservation_no']);
    const status = pick(result, ['status']);
    const replayed = result.replayed === true || result.replayed === 'true';
    const line = ['已确认'];
    if (businessNo) line.push(`编号 ${businessNo}`);
    if (status) line.push(STATUS_LABEL[String(status).toUpperCase()] || status);
    if (replayed) line.push('重复确认，返回原结果');
    box.append(el('p', { class: 'done-line' }, line.join(' · ')));
  } else {
    const button = el('button', {
      type: 'button',
      class: 'confirm',
      disabled: card.phase === 'confirming' ? 'disabled' : null
    }, card.phase === 'confirming' ? '确认中…' : confirmLabel(type));
    if (card.phase !== 'confirming') {
      button.addEventListener('click', () => confirmDraft(card.id));
    }
    box.append(button);
    if (card.error) box.append(errorNode(card.error));
  }
  return box;
}

function renderReservations() {
  const list = $('reservation-list');
  const stamp = new Intl.DateTimeFormat('zh-CN', {
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hour12: false,
    timeZone: 'Asia/Shanghai'
  }).format(new Date());
  $('reservation-meta').textContent = `${state.reservations.length} 条 · ${stamp}`;
  list.replaceChildren();
  if (!state.reservations.length) {
    list.append(el('p', { class: 'empty' }, '还没有预约。确认草案成功后会出现在这里。'));
    return;
  }
  for (const item of state.reservations) {
    const status = String(pick(item, ['status']) || '');
    const upper = status.toUpperCase();
    const badgeClass = upper === 'CONFIRMED' || upper === 'SUCCEEDED' ? 'badge ok'
      : upper === 'CANCELLED' || upper === 'FAILED' ? 'badge stop' : 'badge warn';
    const number = pick(item, ['reservationNo', 'reservation_no', 'businessNo']) || '预约';
    const article = el('article', { class: 'record' },
      el('strong', null, number),
      el('span', { class: badgeClass }, STATUS_LABEL[upper] || status || '未知状态'),
      kv([
        ['实验室', pick(item, ['labCode', 'labId', 'lab_code', 'labName', 'name']) || '—'],
        ['开始', formatTime(pick(item, ['start', 'startTime', 'start_time']))],
        ['结束', formatTime(pick(item, ['end', 'endTime', 'end_time']))],
        ['人数', peopleText(pick(item, ['participantCount', 'participant_count']))]
      ])
    );
    if (upper === 'CONFIRMED' && number !== '预约') {
      const button = el('button', { type: 'button', class: 'secondary' }, '准备取消');
      button.addEventListener('click', () => prepareCancel(number));
      article.append(button);
    }
    list.append(article);
  }
}

function pushLabs(when, labs) {
  const bubble = el('div', { class: 'bubble assistant' },
    el('span', { class: 'role' }, '空位'),
    el('p', null, `${when.date} 14:00–15:00 的查询结果，共 ${labs.length} 条。`)
  );
  if (!labs.length) {
    bubble.append(el('p', { class: 'empty' }, '该时段没有返回实验室。'));
  }
  for (const lab of labs) {
    if (typeof lab === 'string') {
      bubble.append(el('p', null, lab));
      continue;
    }
    const bookable = lab.bookable !== false && lab.available !== false;
    const reason = pick(lab, ['reason', 'message']);
    bubble.append(el('div', { class: 'lab-row' },
      el('strong', null, [pick(lab, ['labCode', 'labId', 'code']), pick(lab, ['name', 'labName'])].filter(Boolean).join(' ') || '实验室'),
      el('span', null, `容量 ${lab.capacity ?? '—'} · ${bookable ? '可约' : '不可约'}${reason ? ` · ${reason}` : ''}`)
    ));
  }
  $('chat-log').append(bubble);
  scrollChat();
}

function pushMessage(kind, text) {
  const title = kind === 'user' ? '我' : kind === 'system' ? '提示' : '助手';
  $('chat-log').append(el('div', { class: `bubble ${kind}` },
    el('span', { class: 'role' }, title),
    el('p', null, text)
  ));
  scrollChat();
}

function pushAssistant(text, citations, requestId) {
  const bubble = el('div', { class: 'bubble assistant' },
    el('span', { class: 'role' }, '助手'),
    el('p', null, text)
  );
  for (const cite of citations) {
    bubble.append(renderCitation(cite));
  }
  if (requestId) bubble.append(el('p', { class: 'mono' }, `requestId ${requestId}`));
  $('chat-log').append(bubble);
  scrollChat();
}

function pushError(error) {
  const bubble = el('div', { class: 'bubble system' },
    el('span', { class: 'role' }, '错误'),
    errorNode(error)
  );
  $('chat-log').append(bubble);
  scrollChat();
}

function renderCitation(cite) {
  if (typeof cite === 'string') return el('div', { class: 'cite' }, cite);
  const title = pick(cite, ['title', 'documentTitle']);
  const version = pick(cite, ['version']);
  const chunk = pick(cite, ['chunkCode', 'chunk_code', 'id']);
  const excerpt = pick(cite, ['excerpt', 'quote', 'text']);
  const head = [`《${title || '未命名'}》`, version, chunk].filter(Boolean).join(' ');
  const block = el('div', { class: 'cite' }, head);
  if (excerpt) block.append(document.createElement('br'), document.createTextNode(`摘录：「${excerpt}」`));
  return block;
}

function markShortcuts(down) {
  $('shortcut-title').textContent = down ? '对话接口未接通，请直接办理' : '快捷操作';
}

function scrollChat() {
  const log = $('chat-log');
  log.scrollTop = log.scrollHeight;
}

function showNotice(error) {
  const notice = $('notice');
  notice.hidden = false;
  notice.replaceChildren(errorNode(error));
}

function hideNotice() {
  const notice = $('notice');
  notice.hidden = true;
  notice.replaceChildren();
}

function errorNode(error) {
  const node = el('p', { class: 'error' },
    el('span', { class: 'code' }, error.code || 'ERROR'),
    error.message || '请求失败'
  );
  if (error.requestId) node.append(el('span', { class: 'mono' }, ` ${error.requestId}`));
  return node;
}

function formatError(error) {
  return `${error.code || 'ERROR'}　${error.message || '请求失败'}`;
}

async function withButton(button, label, task) {
  const previous = button.textContent;
  button.disabled = true;
  button.textContent = label;
  try {
    await task();
  } finally {
    button.disabled = false;
    button.textContent = previous;
  }
}

function expire() {
  sessionStorage.removeItem(TOKEN_KEY);
  resetWorkspace();
  showLogin('登录已失效，请重新登录。');
}

async function api(path, options = {}) {
  const headers = { Accept: 'application/json' };
  if (options.body !== undefined) headers['Content-Type'] = 'application/json';
  if (options.auth !== false) {
    const token = sessionStorage.getItem(TOKEN_KEY);
    if (token) headers.Authorization = `Bearer ${token}`;
  }
  const response = await fetch(path, {
    method: options.method || 'GET',
    headers,
    body: options.body !== undefined ? JSON.stringify(options.body) : undefined
  });
  const text = await response.text();
  let raw = null;
  if (text) {
    try {
      raw = JSON.parse(text);
    } catch {
      raw = { message: cleanText(text) };
    }
  }
  return { ok: response.ok, status: response.status, raw, data: unwrap(raw) };
}

function unwrap(data) {
  if (!data || typeof data !== 'object' || Array.isArray(data)) return data;
  if ('data' in data && (data.code !== undefined || data.success !== undefined)) {
    return data.data === undefined || data.data === null ? data : data.data;
  }
  return data;
}

function pickToken(value) {
  if (!value || typeof value !== 'object') return '';
  for (const key of ['token', 'accessToken', 'access_token', 'jwt']) {
    if (typeof value[key] === 'string' && value[key]) return value[key];
  }
  if (value.data && typeof value.data === 'object') return pickToken(value.data);
  return '';
}

function readError(result) {
  const raw = result?.raw && typeof result.raw === 'object' ? result.raw : {};
  const data = result?.data && typeof result.data === 'object' && !Array.isArray(result.data) ? result.data : {};
  const code = raw.code || data.code || raw.error || (result?.status ? `HTTP_${result.status}` : 'ERROR');
  const message = cleanText(raw.message || data.message || raw.error || `请求失败（${result?.status || '未知'}）`);
  const requestId = raw.requestId || raw.request_id || data.requestId || '';
  return {
    code: String(code),
    message: message || '请求失败',
    requestId: requestId ? String(requestId) : ''
  };
}

function failedBusiness(result) {
  const code = businessCode(result);
  if (!code) return false;
  return !isOkCode(code);
}

function businessCode(result) {
  const raw = result?.raw;
  const data = result?.data;
  const code = raw?.code ?? (data && !Array.isArray(data) ? data.code : undefined);
  return code ? String(code) : '';
}

function isOkCode(code) {
  return ['OK', 'SUCCESS', 'SUCCEEDED', 'CONFIRMED', 'AWAITING_CONFIRM'].includes(String(code).toUpperCase());
}

function draftUsable(result, draft) {
  if (!pick(draft, ['actionId', 'action_id'])) return false;
  if (!result.ok) return false;
  const code = String(draft.code || businessCode(result) || '').toUpperCase();
  return !code || isOkCode(code);
}

function confirmSucceeded(result) {
  if (!result.ok || failedBusiness(result)) return false;
  const data = result.data && typeof result.data === 'object' ? result.data : result.raw;
  const status = String(data?.status || '').toUpperCase();
  return status !== 'FAILED';
}

function pickDraft(value) {
  if (!value || typeof value !== 'object') return null;
  const candidates = [value, value.draft, value.action, value.pendingAction, value.confirmation, value.data];
  for (const item of candidates) {
    if (item && typeof item === 'object' && pick(item, ['actionId', 'action_id'])) return item;
  }
  return null;
}

function pickReply(data) {
  if (typeof data === 'string') return data;
  if (!data || typeof data !== 'object') return '';
  for (const key of ['reply', 'answer', 'content', 'text']) {
    if (typeof data[key] === 'string' && data[key].trim()) return data[key];
  }
  if (typeof data.message === 'string' && data.message.trim() && !pick(data, ['actionId', 'action_id'])) {
    return data.message;
  }
  return '';
}

function pickCitations(data) {
  for (const key of ['citations', 'references', 'sources']) {
    if (Array.isArray(data?.[key])) return data[key];
  }
  return [];
}

function asList(data) {
  if (Array.isArray(data)) return data;
  if (!data || typeof data !== 'object') return [];
  const preferred = ['items', 'labs', 'availableLabs', 'available', 'reservations', 'records', 'list', 'content', 'results', 'rows', 'data'];
  for (const key of preferred) {
    if (Array.isArray(data[key])) return data[key];
  }
  const arrays = Object.values(data).filter(Array.isArray);
  return arrays.length === 1 ? arrays[0] : [];
}

function reservationList(data) {
  const list = asList(data);
  if (list.length || Array.isArray(data)) return list;
  if (hasReservation(data)) return [data];
  return [];
}

function hasReservation(data) {
  return Boolean(data && typeof data === 'object' && pick(data, ['reservationNo', 'reservation_no']));
}

function normalizeUser(data) {
  if (!data || typeof data !== 'object') return null;
  if (data.username || data.role) return data;
  if (data.user && typeof data.user === 'object') return data.user;
  return data;
}

function formatReindex(data) {
  if (data == null || data === '') return '重建请求已完成';
  if (typeof data === 'string') return data;
  const status = pick(data, ['status', 'indexStatus', 'index_status']);
  const reason = pick(data, ['failureReason', 'failure_reason']);
  const version = pick(data, ['version', 'knowledgeVersion', 'knowledge_version']);
  const parts = [];
  if (status) parts.push(`状态 ${status}`);
  if (version) parts.push(`版本 ${version}`);
  if (reason) parts.push(`原因 ${reason}`);
  if (!parts.length && data.message) parts.push(String(data.message));
  if (parts.length) return parts.join(' · ');
  try {
    return JSON.stringify(data);
  } catch {
    return '已返回结果';
  }
}

function pick(obj, keys) {
  const sources = [obj, obj?.payload, obj?.params, obj?.reservation].filter((item) => item && typeof item === 'object');
  for (const source of sources) {
    for (const key of keys) {
      const value = source[key];
      if (value !== undefined && value !== null && value !== '') return value;
    }
  }
  return '';
}

function peopleText(value) {
  return value === '' || value === undefined ? '—' : String(value);
}

function confirmLabel(type) {
  if (type === 'CANCEL_RESERVATION') return '确认取消';
  if (type === 'CREATE_REPAIR') return '确认报修';
  if (type === 'SUBMIT_EXPERIMENT_PLAN') return '确认方案';
  if (type === 'REGISTER_RESULT') return '确认共享结果';
  return '确认预约';
}

async function preparePlan(event) {
  event.preventDefault();
  const body = {
    reservationNo: $('plan-no').value.trim(),
    department: $('plan-dept').value.trim(),
    equipment: $('plan-gear').value.trim(),
    principle: $('plan-principle').value.trim(),
    steps: $('plan-steps').value.trim()
  };
  const response = await api('/api/actions/experiment-plans', { method: 'POST', body });
  if (!response.ok) {
    pushError(response.data);
    return;
  }
  addDraft(response.data);
}

async function prepareResult(event) {
  event.preventDefault();
  const body = {
    reservationNo: $('result-no').value.trim(),
    title: $('result-title').value.trim(),
    summary: $('result-summary').value.trim()
  };
  const response = await api('/api/actions/results', { method: 'POST', body });
  if (!response.ok) {
    pushError(response.data);
    return;
  }
  addDraft(response.data);
}

async function syncRecords() {
  const note = $('record-sync-note');
  note.textContent = '正在同步…';
  const response = await api('/api/records/sync', { method: 'POST', body: {} });
  if (!response.ok) {
    note.textContent = readError(response).message;
    return;
  }
  note.textContent = response.data.detail || '已同步';
  if ($('result-no').value.trim()) loadRecords();
}

async function loadRecords() {
  const view = $('record-view');
  const reservationNo = $('result-no').value.trim();
  view.replaceChildren();
  if (!reservationNo) {
    view.append(el('p', { class: 'empty' }, '先填写预约编号。'));
    return;
  }
  const response = await api('/api/collaborations?reservationNo=' + encodeURIComponent(reservationNo));
  if (!response.ok) {
    view.append(el('p', { class: 'empty' }, readError(response).message));
    return;
  }
  const row = response.data || {};
  const blocks = [
    ['方案', row.planNo || '还没有'],
    ['院系', row.department || '—'],
    ['设备', row.equipment || '—'],
    ['原理', row.principle || '—'],
    ['步骤', row.steps || '—']
  ];
  view.append(el('article', { class: 'record' }, el('strong', null, reservationNo), kv(blocks)));
  const results = Array.isArray(row.results) ? row.results : [];
  if (!results.length) {
    view.append(el('p', { class: 'empty' }, '还没有结果说明。仓库里新推的分析同步后会出现在这里。'));
    return;
  }
  for (const item of results) {
    const kind = item.storageKind === 'GIT' ? '私有仓库' : '本机';
    view.append(el('article', { class: 'record' },
      el('strong', null, item.title || item.resultNo || '记录'),
      el('span', { class: 'badge ok' }, kind),
      kv([
        ['编号', item.resultNo || '—'],
        ['位置', item.objectKey || '—'],
        ['说明', item.summary || '—']
      ])
    ));
  }
}

async function loadEngineerPlans() {
  const response = await api('/api/engineer/plans');
  const list = $('engineer-list');
  list.replaceChildren();
  if (!response.ok) {
    list.append(el('p', { class: 'empty' }, '待做实验暂时读不出来。'));
    return;
  }
  const rows = Array.isArray(response.data) ? response.data : [];
  if (!rows.length) {
    list.append(el('p', { class: 'empty' }, '还没有已确认的实验方案。'));
    return;
  }
  for (const row of rows) {
    const late = row.leadStatus === 'SHORT';
    list.append(el('article', { class: 'record' },
      el('strong', null, row.reservationNo || '预约'),
      el('span', { class: late ? 'badge warn' : 'badge ok' }, late ? '不足两天' : '已提前'),
      kv([
        ['实验室', row.labCode || '—'],
        ['开始', formatTime(row.start)],
        ['来访', [row.username, row.department].filter(Boolean).join(' · ') || '—'],
        ['设备', row.equipment || '—'],
        ['原理', row.principle || '—'],
        ['步骤', row.steps || '—']
      ])
    ));
  }
}

function formatTime(value) {
  if (!value) return '—';
  const text = String(value);
  const matched = text.match(/^(\d{4}-\d{2}-\d{2})[T ](\d{2}:\d{2})/);
  return matched ? `${matched[1]} ${matched[2]}` : text;
}

function cleanText(value) {
  const text = String(value ?? '').replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();
  return text.length > 240 ? `${text.slice(0, 240)}…` : text;
}

function nextOpenSlot() {
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone: 'Asia/Shanghai',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit'
  }).formatToParts(new Date());
  const year = Number(parts.find((part) => part.type === 'year').value);
  const month = Number(parts.find((part) => part.type === 'month').value);
  const day = Number(parts.find((part) => part.type === 'day').value);
  const now = Date.now();
  for (let add = 0; add <= 7; add += 1) {
    const cursor = new Date(Date.UTC(year, month - 1, day + add));
    const weekday = cursor.getUTCDay();
    if (weekday === 0 || weekday === 6) continue;
    const date = cursor.toISOString().slice(0, 10);
    const startMs = Date.parse(`${date}T14:00:00+08:00`);
    if (startMs <= now) continue;
    return {
      date,
      start: `${date}T14:00:00+08:00`,
      end: `${date}T15:00:00+08:00`
    };
  }
  const fallback = new Date(Date.UTC(year, month - 1, day + 1)).toISOString().slice(0, 10);
  return {
    date: fallback,
    start: `${fallback}T14:00:00+08:00`,
    end: `${fallback}T15:00:00+08:00`
  };
}

function el(tag, attrs, ...children) {
  const node = document.createElement(tag);
  if (attrs) {
    for (const [key, value] of Object.entries(attrs)) {
      if (value == null || value === false) continue;
      if (key === 'class') node.className = value;
      else node.setAttribute(key, value === true ? '' : value);
    }
  }
  for (const child of children.flat()) {
    if (child == null || child === false) continue;
    node.append(child instanceof Node ? child : document.createTextNode(String(child)));
  }
  return node;
}

function kv(rows) {
  const list = el('dl', { class: 'kv' });
  for (const [name, value] of rows) {
    list.append(el('dt', null, name), el('dd', null, value));
  }
  return list;
}
