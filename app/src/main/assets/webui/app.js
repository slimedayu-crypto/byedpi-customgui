/* ByeByeDPI web UI — HTML/CSS presentation with a thin Android bridge. */
(function () {
  'use strict';

  const THEMES = [
    { id: 'system', name: 'Системная', bg: '#101513', accent: '#c9fa83', group: 'system' },
    { id: 'light', name: 'Светлая', bg: '#f2f4ed', accent: '#306025', group: 'light' },
    { id: 'dark', name: 'Тёмная', bg: '#101513', accent: '#c9fa83', group: 'dark' },
    { id: 'minimal', name: 'Минимал', bg: '#f7f7f7', accent: '#111111', group: 'styles' },
    { id: 'terminal', name: 'Терминал', bg: '#03130a', accent: '#39ff88', group: 'styles' },
    { id: 'bento', name: 'Бенто', bg: '#101014', accent: '#ff8fb1', group: 'styles' },
    { id: 'aurora', name: 'Аврора', bg: '#0a0b18', accent: '#9d7cff', group: 'styles' },
    { id: 'brutal', name: 'Брутал', bg: '#f2f2f2', accent: '#000000', group: 'styles' },
    { id: 'soft', name: 'Мягкий', bg: '#141826', accent: '#8fb8ff', group: 'styles' },
    { id: 'gauge', name: 'Прибор', bg: '#101114', accent: '#ffb13b', group: 'styles' },
    { id: 'dotmatrix', name: 'Dot-matrix', bg: '#050505', accent: '#ff2f2f', group: 'styles' },
    { id: 'flow', name: 'Течение', bg: '#062a2a', accent: '#7fffe0', group: 'styles' },
    { id: 'orbit', name: 'Орбита', bg: '#0e1029', accent: '#d4ff3f', group: 'styles' },
    { id: 'stamp', name: 'Штамп', bg: '#f3edda', accent: '#b3261e', group: 'styles' },
    { id: 'metro', name: 'Метро', bg: '#f6f6f6', accent: '#e2231a', group: 'styles' },
    { id: 'tuner', name: 'Тюнер', bg: '#241708', accent: '#f0c070', group: 'styles' },
    { id: 'bricks', name: 'Кирпичики', bg: '#fdf3d8', accent: '#e63946', group: 'styles' },
    { id: 'pixel', name: 'Пиксель', bg: '#0b1026', accent: '#33e06a', group: 'styles' },
    { id: 'doge', name: 'Вау-обход', bg: '#ffd93b', accent: '#e8332a', group: 'styles' },
    { id: 'win98', name: 'Ошибка 98', bg: '#008080', accent: '#000080', group: 'styles' },
    { id: 'impact', name: 'Impact', bg: '#0b0b0c', accent: '#ff3b30', group: 'styles' },
    { id: 'sigma', name: 'Сигма', bg: '#0e0d0a', accent: '#e6c268', group: 'styles' }
  ];

  const DNS = [
    { id: '1.1.1.1', label: 'Cloudflare' },
    { id: '8.8.8.8', label: 'Google' },
    { id: '77.88.8.8', label: 'Яндекс' },
    { id: '', label: 'Системный' }
  ];

  let state = null;
  let tab = 'home';
  let pendingTheme = null;
  let themeGroup = 'styles';
  let appsDraft = null;
  let appsQuery = '';
  const pageSize = 60;
  let shownApps = pageSize;
  let tuneState = null;
  let editorDraft = null;
  let sheetTrigger = null;

  const $ = (id) => document.getElementById(id);
  const esc = (v) => String(v == null ? '' : v)
    .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  const bridge = () => window.Native && typeof window.Native.postMessage === 'function';
  function call(name, ...args) {
    if (bridge()) window.Native.postMessage(JSON.stringify([name, ...args]));
  }
  const bool = (v) => v === true || v === 'true';

  function demoState() {
    return {
      theme: 'dark', tab: tab, running: false, mode: 'vpn', runMode: 'vpn',
      proxy: '127.0.0.1:1080', strategyCmd: '-q2 -s2 -s3+s -r3 -s4 -r4 -s5+s',
      strategyName: 'Сигма', cmdEnabled: true, animations: true, dnsIp: '1.1.1.1',
      ipv6: false, autoStrategy: false, autoConnect: false, autoStart: false,
      filterMode: 'blacklist', selectedCount: 2,
      selectedApps: ['com.zhiliaoapp.musically', 'org.telegram.messenger'], version: 'debug',
      strategies: [
        { name: 'Сигма', cmd: '-q2 -s2 -s3+s -r3 -s4 -r4 -s5+s' },
        { name: 'Бета', cmd: '-d1 -s3+s -a1' },
        { name: 'Омега', cmd: '-o1 -a1 -r-5+se' },
        { name: 'NPC', cmd: '-d1 -s1+s -d3+s -s6+s' }
      ],
      apps: [
        { label: 'TikTok', pkg: 'com.zhiliaoapp.musically', selected: true },
        { label: 'Telegram', pkg: 'org.telegram.messenger', selected: true },
        { label: 'YouTube', pkg: 'com.google.android.youtube', selected: false },
        { label: '2ГИС', pkg: 'ru.dublgis.dgismobile', selected: false },
        { label: 'Anixart', pkg: 'com.swiftsoft.anixartd', selected: false }
      ]
    };
  }

  let appsCache = null;
  let appRows = new Map();
  let renderedQuery = null;

  function loadApps() {
    if (appsCache === null) {
      appsCache = [];
      call('requestApps');
    }
    return appsCache;
  }

  function sameAppFilter(draft) {
    const saved = new Set(state.selectedApps || []);
    return saved.size === draft.packages.size && draft.mode === state.filterMode &&
      Array.from(draft.packages).every(pkg => saved.has(pkg));
  }

  function editAppFilter() {
    if (!appsDraft) {
      appsDraft = { mode: state.filterMode, packages: new Set(state.selectedApps || []) };
    }
    return appsDraft;
  }

  let lastSnapshot = '';
  function applyState(raw, restoreTab = false) {
    if (typeof raw === 'string' && raw === lastSnapshot) return;
    let next;
    try { next = typeof raw === 'string' ? JSON.parse(raw) : raw; }
    catch (e) { console.error(e); return; }
    if (!next || !next.theme) return;
    lastSnapshot = typeof raw === 'string' ? raw : '';
    const prev = state;
    state = next;
    if (state.apps && state.apps !== appsCache) {
      appsCache = state.apps;
      renderedQuery = null;
    }
    if (appsDraft && sameAppFilter(appsDraft)) appsDraft = null;
    if (restoreTab) {
      const saved = state.tab === 'editor' || state.tab === 'tune' ? 'strategies' : state.tab;
      if (['home', 'strategies', 'apps', 'settings'].includes(saved)) tab = saved;
    }
    if (!prev || state.theme !== prev.theme) {
      if (prev) document.body.classList.remove('theme-' + prev.theme);
      document.body.classList.add('theme-' + state.theme);
    }
    document.body.classList.toggle('no-anim', !bool(state.animations));
    render();
  }

  function render() {
    if (!state) return;
    document.body.classList.toggle('is-on', bool(state.running));
    renderNav();
    // Only the visible screen is rebuilt: hidden screens are refreshed when the
    // user opens them, which keeps taps and preference changes responsive.
    if (tab === 'home') renderHome();
    else if (tab === 'strategies') {
      renderStrategies();
      renderInlineTune();
    } else if (tab === 'tune') renderTune();
    else if (tab === 'apps') renderApps();
    else if (tab === 'editor') renderEditor();
    else if (tab === 'settings') renderSettings();
  }

  function renderNav() {
    const activeTab = tab === 'tune' || tab === 'editor' ? 'strategies' : tab;
    document.querySelectorAll('#tabbar .tab').forEach(btn => {
      const active = btn.dataset.tab === activeTab;
      btn.classList.toggle('active', active);
      if (active) btn.setAttribute('aria-current', 'page');
      else btn.removeAttribute('aria-current');
    });
    document.querySelectorAll('.screen').forEach(s => {
      s.classList.toggle('active', s.id === 'screen-' + tab);
    });
  }

  function renderHome() {
    const running = bool(state.running);
    const mode = (running ? state.runMode : state.mode) === 'proxy' ? 'Proxy' : 'VPN';
    $('homeEyebrow').textContent = mode;
    $('homeTitle').textContent = running ? 'Подключено' : 'Отключено';
    $('homeSub').textContent = running ? 'Соединение активно' : mode + ' готов к запуску';
    $('powerBtn').classList.toggle('on', running);
    $('powerLabel').textContent = running ? 'Отключить' : 'Подключить';
    const scene = Scenes.has(state.theme);
    document.body.classList.toggle('has-scene', scene);
    const power = $('powerBtn');
    power.setAttribute('aria-label', $('powerLabel').textContent);
    if (scene) {
      power.dataset.scene = state.theme;
      const title = Scenes.titles[state.theme];
      if (title) $('homeTitle').textContent = title[Number(running)];
      const html = Scenes.hero(state.theme, running, {
        ...state, proxy: esc(state.proxy), network: esc(state.network || 'Сеть')
      });
      if ($('scene').markup !== html) {
        $('scene').innerHTML = html;
        $('scene').markup = html;
      }
    } else {
      delete power.dataset.scene;
      $('scene').replaceChildren();
      $('scene').markup = '';
    }
    if (mode === 'Proxy') $('homeSub').textContent = `SOCKS5 / HTTP CONNECT · ${state.ipv6 ? 'IPv4 + IPv6' : 'IPv4'} · укажите адрес в приложении`;
    $('homeStrategyName').textContent = state.strategyName || (state.strategyCmd ? 'Текущая команда' : 'Выбрать стратегию');
    $('homeStrategyCmd').textContent = state.strategyCmd || '';
    $('chipProxy').textContent = state.proxy || '—';
    $('chipNetwork').textContent = state.network || '—';
    const n = Number(state.selectedCount || 0);
    const bySelected = state.filterMode === 'whitelist';
    const byExcluded = state.filterMode === 'blacklist';
    $('chipApps').textContent = byExcluded
      ? (n === 0 ? 'Все' : 'Кроме ' + n)
      : bySelected
        ? (n === 0 ? 'Не выбраны' : 'Выбрано ' + n)
        : 'Все';

    const best = state.best || null;
    const bestCard = $('homeBest');
    if (best && best.cmd && best.score > 0) {
      bestCard.hidden = false;
      bestCard.dataset.cmd = best.cmd;
      const active = normCmd(best.cmd) === normCmd(state.strategyCmd);
      bestCard.disabled = active;
      $('homeBestAction').textContent = active ? 'Уже применяется' : 'Применить';
      $('homeBestPct').textContent = (best.percent || 0) + '% · ' + (best.score || 0) + '/' + (best.total || 0) + latencyText(best.latency);
      $('homeBestBar').style.width = Math.min(100, best.percent || 0) + '%';
      $('homeBestCmd').textContent = best.cmd;
    } else {
      bestCard.hidden = true;
    }
  }

  // Commands arrive from several sources (pinned history, the asset list and
  // the live test state), so compare them whitespace-insensitively.
  const normCmd = (c) => String(c || '').trim().replace(/\s+/g, ' ');

  const latencyText = value => Number.isFinite(value) ? ` · ${value} мс` : '';

  function bestDetails(score, total, reachable, latency, attemptScore, verification) {
    const units = attemptScore ? `Успешных попыток ${score}/${total}` : `HTTP 2xx · ${score}/${total} · ответили ${reachable ?? score}`;
    const status = verification === 'confirmed' ? ' · подтверждено'
      : verification === 'not_confirmed' ? ' · не подтверждено'
      : attemptScore && total === 1 ? ' · один замер' : '';
    return units + latencyText(latency) + status;
  }

  function showBest(score, total) {
    const board = $('bestScore');
    const done = Math.max(0, Number(total) || 0);
    const ok = Math.min(done, Math.max(0, Number(score) || 0));
    // Individual domains up to 64 targets. Larger lists use proportional groups.
    const dots = Math.min(64, done);
    let ring = '';
    if (state.theme === 'orbit' && dots) {
      const lit = Math.round(ok * dots / done);
      ring = '<svg class="result-orbit" aria-hidden="true" viewBox="0 0 160 160">';
      if (dots < 7) {
        const length = 2 * Math.PI * 72;
        const arc = length / dots - (dots > 1 ? 9 : 0);
        for (let i = 0; i < dots; i++) {
          ring += `<circle cx="80" cy="80" r="72" fill="none" stroke="var(--${i < lit ? 'accent' : 'muted'})" stroke-width="6" stroke-linecap="round" stroke-dasharray="${arc} ${length}" transform="rotate(${360 * i / dots - 90} 80 80)" opacity="${i < lit ? 1 : .32}"/>`;
        }
      } else {
        for (let i = 0; i < dots; i++) {
          ring += `<circle cx="80" cy="7" r="${Math.min(5, 190 / dots)}" transform="rotate(${360 * i / dots} 80 80)" fill="var(--${i < lit ? 'accent' : 'muted'})" opacity="${i < lit ? 1 : .32}"/>`;
        }
      }
      ring += '</svg>';
    }
    const html = ring + (done ? `${ok}<i>/${done}</i>` : '—<i>/—</i>');
    if (board.lastMarkup !== html) {
      board.innerHTML = html;
      board.lastMarkup = html;
    }
  }

  function renderStrategies() {
    const list = $('strategyList');
    const live = {};
    ((tuneState && tuneState.strategies) || []).forEach(x => {
      live[normCmd(x.cmd)] = x;
    });

    const items = (state.strategies || []).map(s => {
      const l = live[normCmd(s.cmd)];
      if (!l || (!l.total && !l.done)) return s;
      const done = l.done || (l.completed ? l.total : 0);
      return Object.assign({}, s, {
        score: l.success || 0,
        total: l.total || 0,
        done,
        percent: done > 0 ? Math.round((l.success || 0) * 100 / done) : 0,
        tested: done > 0 || !!l.total,
        error: l.error, latency: l.latency, reliable: l.reliable, cost: l.cost, verification: l.verification, attemptScore: l.attemptScore,
        running: !!l.total && !l.completed
      });
    });

    // A running test can know about a command that is not in the saved list
    // yet (for example a freshly merged strategy). Show it right away.
    const known = new Set(items.map(i => normCmd(i.cmd)));
    Object.keys(live).forEach(key => {
      const l = live[key];
      if (known.has(key) || !l.total) return;
      const done = l.done || (l.completed ? l.total : 0);
      items.push({
        name: '', cmd: l.cmd, score: l.success || 0, total: l.total, done,
        percent: done > 0 ? Math.round((l.success || 0) * 100 / done) : 0,
        tested: true, error: l.error, latency: l.latency, reliable: l.reliable, cost: l.cost, verification: l.verification, attemptScore: l.attemptScore, running: !!l.total && !l.completed
      });
    });

    const currentCommand = normCmd(state.strategyCmd);
    const isCurrent = command => normCmd(command) === currentCommand;
    items.sort((a, b) => Number(isCurrent(b.cmd)) - Number(isCurrent(a.cmd)) ||
      Number(!!a.error) - Number(!!b.error) ||
      (b.percent || 0) - (a.percent || 0) ||
      (b.reliable ?? b.percent ?? 0) - (a.reliable ?? a.percent ?? 0) ||
      (a.cost ?? a.latency ?? Infinity) - (b.cost ?? b.latency ?? Infinity) ||
      (a.latency ?? Infinity) - (b.latency ?? Infinity) ||
      (b.score || 0) - (a.score || 0));

    const best = (state.best && state.best.total > 0) ? state.best : null;
    if (best) {
      showBest(best.score, best.total);
      $('bestSub').textContent = bestDetails(best.score, best.total, best.reachable, best.latency, best.attemptScore, best.verification);
    } else {
      showBest(0, 0);
      $('bestSub').textContent = 'проверка ещё не запускалась';
    }

    const count = Number(state.recheckCount) || 0;
    $('recheckBest').hidden = count === 0 || !!tuneState?.running;
    $('recheckBest').textContent = `Перепроверить лучшие (${count}) · по 3 запроса`;
    $('checkTargets').textContent = (state.targets || 'Цели проверки') + '  ›';
    $('checkTargets').disabled = !!(tuneState && tuneState.running);
    const markup = items.length ? items.map((s, index) => {
      const active = isCurrent(s.cmd);
      const tested = !!s.tested && !s.error;
      const errorLabel = s.error === 'INTERRUPTED' ? 'Прервано' : 'Ошибка';
      const done = Number(s.done || 0);
      const denom = done || Number(s.total || 0);
      const pct = tested && denom > 0 ? Math.floor(Number(s.score || 0) * 100 / denom) : 0;
      const running = !!s.running && !done;
      const tone = !tested ? 'none' : pct >= 90 ? 'good' : pct >= 50 ? 'mid' : 'bad';
      return `
      <button class="strategy-row ${active ? 'active' : ''}"
              data-action="apply-row" data-cmd="${esc(s.cmd)}" aria-pressed="${active}" style="--p:${pct}">
        <span class="rank">${Scenes.rank(state.theme, index)}</span>
        <span class="verdict ${Scenes.verdictTone(state.theme, pct)}">${Scenes.verdict(state.theme, pct, tested)}</span>
        <span class="grow">
          ${s.name ? `<span class="strategy-name">${esc(s.name)}</span>` : ''}
          <span class="strategy-cmd mono">${esc(s.cmd)}</span>
        </span>
        <span class="strategy-metric">
          <span class="strategy-score ${tone}">${s.error ? errorLabel : running ? 'Проверяется' : tested && denom > 0 ? pct + '%' : '—'}</span>
          ${active ? '<span>Активна</span>' : !s.attemptScore ? `<span>${tested && denom > 0 ? Number(s.score || 0) + '/' + denom : 'Нет результата'}</span>` : ''}
          ${s.attemptScore && denom > 0 ? `<span>Попытки ${Number(s.score || 0)}/${denom}</span>` : ''}
          ${typeof s.latency === 'number' ? `<span>${s.latency} мс</span>` : ''}
          ${s.verification === 'confirmed' ? '<span>✓ Подтверждено</span>' : ''}
        </span>
        <span class="seg" aria-hidden="true"><i style="--p:${tested ? pct : 0}"></i></span>
      </button>`;
    }).join('') : `
      <div class="empty">
        <p>Список стратегий пуст.</p>
        <p class="muted">Запустите проверку — найденные стратегии появятся здесь.</p>
      </div>`;
    if (list.markup !== markup) {
      list.markup = markup;
      list.innerHTML = markup;
    }
  }

  function renderApps() {
    const { mode, packages } = appsDraft || {
      mode: state.filterMode, packages: new Set(state.selectedApps || [])
    };
    document.querySelectorAll('#appsMode button').forEach(button => {
      const active = button.dataset.mode === mode;
      button.classList.toggle('active', active);
      button.setAttribute('aria-pressed', String(active));
    });
    const needsApps = mode === 'whitelist' && packages.size === 0;
    const changePending = !!appsDraft && !sameAppFilter(appsDraft);
    $('appsApply').disabled = !changePending || needsApps;
    const hint = needsApps ? 'Выберите хотя бы одно приложение'
      : mode === 'whitelist' ? 'Через VPN: ' + packages.size
      : mode === 'blacklist' ? 'Напрямую: ' + packages.size
      : 'Обрабатываются все приложения';
    $('appsHint').textContent = hint + (changePending && !needsApps ? ' · есть изменения' : '');

    const installed = loadApps();
    const query = appsQuery.trim().toLowerCase();
    const key = JSON.stringify([query, mode, shownApps, ...packages]);
    if (renderedQuery !== key) {
      renderedQuery = key;
      const sorted = installed.slice().sort((a, b) => Number(packages.has(b.pkg)) - Number(packages.has(a.pkg)));
      renderAppRows(sorted, query);
    }
    appRows.forEach((row, pkg) => {
      const selected = packages.has(pkg);
      row.querySelector('.tag').textContent = Scenes.appTag(state.theme, selected);
      if (row.getAttribute('aria-pressed') === String(selected)) return;
      row.classList.toggle('selected', selected);
      row.setAttribute('aria-pressed', String(selected));
      row.querySelector('.check').textContent = selected ? '✓' : '';
    });

    const known = new Set(installed.map(app => app.pkg));
    document.querySelectorAll('[data-quick]').forEach(chip => {
      const matching = (QUICK_APPS[chip.dataset.quick] || []).filter(pkg => known.has(pkg));
      const active = mode !== 'disable' && matching.length > 0 && matching.every(pkg => packages.has(pkg));
      chip.disabled = matching.length === 0;
      chip.classList.toggle('selected', active);
      chip.setAttribute('aria-pressed', String(active));
    });
  }

  function renderAppRows(installed, query) {
    const list = $('appsList');
    const apps = installed.filter(app =>
      !query || app.label.toLowerCase().includes(query) || app.pkg.toLowerCase().includes(query));
    if (appObserver) appObserver.disconnect();
    visibleIcons.clear();
    list.innerHTML = apps.slice(0, shownApps).map(app => `
      <button class="row-card app" data-action="app" data-pkg="${esc(app.pkg)}" aria-pressed="false">
        <img class="app-icon" alt="" src="${icons.get(app.pkg) || PIXEL}">
        <span class="grow">
          <span class="title">${esc(app.label)}</span>
          <span class="sub mono">${esc(app.pkg)}</span><span class="tag"></span>
        </span>
        <span class="check" aria-hidden="true"></span>
      </button>`).join('') || `<p class="empty">${appsLoading ? 'Загружаем приложения…'
        : query ? 'Приложения не найдены' : 'Список приложений пуст'}</p>`;
    if (apps.length > shownApps) {
      const more = document.createElement('button');
      more.className = 'btn ghost';
      more.style.gridColumn = '1 / -1';
      more.textContent = 'Показать ещё · ' + (apps.length - shownApps);
      more.onclick = () => { shownApps += pageSize; renderApps(); };
      list.appendChild(more);
    }
    appRows = new Map(Array.from(list.querySelectorAll('[data-pkg]'), row => [row.dataset.pkg, row]));
    appRows.forEach((row, pkg) => {
      if (appObserver && !icons.has(pkg)) appObserver.observe(row);
    });
    if (!appObserver) scheduleIcons();
  }

  const PIXEL = 'data:image/gif;base64,R0lGODlhAQABAAAAACw=';
  const icons = new Map();
  const visibleIcons = new Set();
  let appsLoading = true;
  let iconsPending = false;
  let iconFrame = false;
  const appObserver = typeof IntersectionObserver === 'function' ? new IntersectionObserver(entries => {
    entries.forEach(entry => {
      const pkg = entry.target.dataset.pkg;
      if (entry.isIntersecting && !icons.has(pkg)) visibleIcons.add(pkg);
      else visibleIcons.delete(pkg);
    });
    scheduleIcons();
  }, { root: $('main'), rootMargin: '56px 0px' }) : null;

  function scheduleIcons() {
    if (iconsPending || iconFrame || tab !== 'apps' || !bridge()) return;
    iconFrame = true;
    requestAnimationFrame(() => {
      iconFrame = false;
      if (tab !== 'apps' || iconsPending) return;
      const packages = [];
      if (appObserver) {
        visibleIcons.forEach(pkg => { if (packages.length < 8) packages.push(pkg); });
      } else {
        const viewport = $('main').getBoundingClientRect();
        for (const [pkg, row] of appRows) {
          const bounds = row.getBoundingClientRect();
          if (row.querySelector('img').src === PIXEL && !icons.has(pkg) && bounds.bottom >= viewport.top && bounds.top <= viewport.bottom) packages.push(pkg);
          if (packages.length === 8) break;
        }
      }
      if (packages.length === 0) return;
      iconsPending = true;
      call('requestIcons', JSON.stringify(packages));
    });
  }

  function renderTune() {
    const t = tuneState;
    const running = !!(t && t.running);
    const strategies = (t && t.strategies) || [];
    const best = t && t.bestTotal ? t.bestScore : null;

    $('tuneBest').textContent = best == null ? '—' : best;
    $('tuneTotal').textContent = t && t.bestTotal ? '/' + t.bestTotal : '';
    const pct = t && t.bestTotal ? Math.round(t.bestScore * 100 / t.bestTotal) : 0;
    $('tuneBar').style.width = pct + '%';
    $('tuneBestCmd').textContent = t && t.bestCommand ? t.bestCommand : 'Проверка ещё не запускалась';
    $('tuneHint').textContent = running
      ? 'Проверка ' + Math.max(1, t.current) + ' из ' + t.total + ' · не закрывайте приложение'
      : t && t.failed ? 'Не удалось запустить проверку. Попробуйте ещё раз.'
      : t && t.interrupted ? 'Прошлая проверка была прервана'
      : strategies.length ? 'Проверено стратегий: ' + strategies.filter(s => s.completed && !s.error).length
      : 'Нажмите «Начать проверку» — это займёт несколько минут';
    $('tuneStart').disabled = running;
    $('tuneStop').disabled = !running;
    $('tuneStop').textContent = t && t.stopping ? 'Останавливаю…' : 'Остановить';

    const list = $('tuneList');
    list.innerHTML = strategies.length ? strategies.map((s, i) => `
      <div class="row-card tune-row ${s.cmd === (t.bestCommand || '') ? 'selected' : ''}">
        <span class="idx">${String(i + 1).padStart(2, '0')}</span>
        <span class="grow">
          <span class="title mono">${esc(s.cmd)}</span>
        </span>
        ${s.error ? `<span class="score">${s.error === 'INTERRUPTED' ? 'Прервано' : 'Ошибка'}</span>` : s.completed
          ? `<button class="score apply-btn" data-action="apply-strategy" data-cmd="${esc(s.cmd)}">
               ${s.success}<small>/${s.total}</small><em>Применить</em>
             </button>`
          : `<span class="score">${running && i + 1 === t.current ? '…' : '—'}</span>`}
      </div>`).join('') : `
      <div class="empty">
        <p>Пока нет результатов.</p>
        <p class="muted">Лучшая стратегия сохранится и её можно будет применить.</p>
      </div>`;
  }

  function renderInlineTune() {
    const t = tuneState;
    if (!t) return;
    const list = t.strategies || [];
    const running = !!t.running;
    const checked = t.finishedCount ?? list.filter(s => s.completed && !s.error).length;

    $('inlineStart').disabled = running;
    $('recheckBest').hidden = running || !(state.recheckCount > 0);
    $('tiktokStart').disabled = running;
    $('inlineStop').disabled = !running;
    $('inlineStop').textContent = t.stopping ? 'Стоп…' : 'Стоп';

    // During a run show the best partial result (3/7, 8/12, …) so numbers keep
    // moving without waiting for the full check to finish.
    const live = list.filter(s => !s.error && (s.done || (s.completed ? s.total : 0)) > 0)
      .map(s => {
        const done = s.done || s.total || 0;
        return { score: s.success || 0, done, pct: done ? (s.success || 0) * 100 / done : 0 };
      })
      .sort((a, b) => b.pct - a.pct || b.score - a.score)[0];

    if (!running && (t.failed || t.interrupted)) {
      $('bestSub').textContent = t.failed ? 'Проверьте сеть и настройки прокси' : 'Проверка прервана · завершено ' + checked + (t.total ? ' из ' + t.total : '');
    } else if (running && live) {
      showBest(live.score, live.done);
      $('bestSub').textContent = Math.round(live.pct) + '% HTTP 2xx · идёт проверка';
    } else if (t.bestTotal) {
      showBest(t.bestScore, t.bestTotal);
      $('bestSub').textContent = bestDetails(t.bestScore, t.bestTotal, t.bestReachable, t.bestLatency, t.bestAttemptScore, t.bestVerification);
    } else if (running) {
      $('bestSub').textContent = 'идёт проверка · проверено стратегий: ' + checked;
    }
  }

  function renderEditor() {
    const command = editorDraft === null ? state.command || '' : editorDraft;
    if ($('cmdInput').value !== command) $('cmdInput').value = command;
    $('cmdPresets').innerHTML = (state.strategies || []).map(s => `
      <button class="chip" data-action="preset" data-cmd="${esc(s.cmd)}">${esc(s.name || s.cmd)}</button>`).join('');
  }

  function renderSettings() {
    const anims = bool(state.animations);
    $('themeTitle').textContent = (THEMES.find(t => t.id === state.theme) || THEMES[0]).name;
    $('themeSub').textContent = 'Тема · анимации ' + (anims ? 'включены' : 'выключены');
    const t = THEMES.find(x => x.id === state.theme) || THEMES[0];
    $('themeDot').style.background = `radial-gradient(circle at 35% 35%, ${t.accent}, ${t.bg} 72%)`;

    const mode = state.mode === 'proxy' ? 'proxy' : 'vpn';
    const dnsIp = state.dnsIp == null ? '1.1.1.1' : state.dnsIp;
    const dnsChips = DNS.map(d => `
      <button class="chip ${dnsIp === d.id ? 'active' : ''}" data-action="dns" data-ip="${esc(d.id)}">
        ${esc(d.label)}</button>`).join('') +
      `<button class="chip" data-action="dns-custom">Свой…</button>`;

    const list = $('settingsList');
    const scroll = $('main').scrollTop;
    const markup = `
      <div class="cat">ПОДКЛЮЧЕНИЕ</div>
      <div class="set-block">
        <div class="set-label">Режим</div>
        <div class="segmented" id="modeSeg">
          <button data-action="mode" data-mode="vpn" class="${mode === 'vpn' ? 'active' : ''}">VPN</button>
          <button data-action="mode" data-mode="proxy" class="${mode === 'proxy' ? 'active' : ''}">Proxy</button>
        </div>
      </div>
      ${mode === 'vpn' ? `<div class="set-block">
        <div class="set-label">DNS</div>
        <div class="chips">${dnsChips}</div>
      </div>` : ''}
      ${rowLink('settings', 'SOCKS5 · ' + state.proxy, mode === 'proxy' ? 'Для HTTPS доступен HTTP CONNECT на том же порту' : 'Адрес и порт локального прокси')}
      ${rowLink('speed', 'Сравнить скорость', 'Напрямую и через ByeByeDPI')}
      ${rowSwitch('ipv6', 'IPv6', state.ipv6 ? 'IPv4 и IPv6 · для доменов приоритет IPv4' : 'Только IPv4 · VPN, прокси и проверка стратегий', bool(state.ipv6))}
      <div class="cat">АВТОМАТИЗАЦИЯ</div>
      ${rowSwitch('auto_strategy_enable', 'Автоподбор стратегии', 'Проверять стратегии автоматически', bool(state.autoStrategy))}
      ${rowSwitch('auto_connect', 'Автоподключение', 'При открытии приложения', bool(state.autoConnect))}
      ${rowSwitch('autostart', 'Автозапуск', 'При включении устройства', bool(state.autoStart))}
      <div class="cat">BYEDPI</div>
      ${rowLink('editor', 'Редактор', state.cmdEnabled ? 'Своя команда ByeDPI' : 'Командная строка выключена')}
      ${rowLink('test', 'Подбор стратегий', 'Проверка доменов и стратегий')}
      ${rowLink('domains', 'Списки доменов', 'Пользовательские списки')}
      <div class="cat">ИНТЕРФЕЙС</div>
      ${rowLink('native', 'Перейти в нативный интерфейс', 'Открывать приложение без WebView')}
      ${rowSwitch('theme_animations', 'Анимации темы', 'Короткие переходы между меню', anims)}
      <div class="cat">О ПРИЛОЖЕНИИ</div>
      ${rowLink('license', 'Лицензия', 'GNU General Public License v3.0')}
      <div class="set-row static">
        <span class="grow"><span class="title">Версия</span>
        <span class="sub">ByeDPI Android ${esc(state.version || '')}</span></span>
      </div>`;
    if (list.markup !== markup) {
      list.markup = markup;
      list.innerHTML = markup;
      $('main').scrollTop = scroll;
      applySettingsSearch();
    }
  }

  function rowSwitch(key, title, sub, checked) {
    return `<div class="set-row">
      <span class="grow"><span class="title">${esc(title)}</span><span class="sub">${esc(sub)}</span></span>
      <button class="switch ${checked ? 'on' : ''}" role="switch" aria-label="${esc(title)}" aria-checked="${checked}"
              data-action="switch" data-key="${esc(key)}" data-value="${checked}"></button>
    </div>`;
  }

  function rowLink(action, title, sub) {
    return `<button class="set-row" data-action="${action === 'license' ? 'license' : 'open'}"
              ${action === 'license' ? '' : `data-screen="${esc(action)}"`}>
      <span class="grow"><span class="title">${esc(title)}</span><span class="sub">${esc(sub)}</span></span>
      <span class="chev">›</span>
    </button>`;
  }

  function applySettingsSearch() {
    const q = ($('settingsSearch').value || '').trim().toLowerCase();
    const list = $('settingsList');
    let visibleInSection = false;
    const nodes = Array.from(list.children);
    nodes.forEach(node => {
      if (node.classList.contains('cat')) {
        node.dataset.pending = '1';
        node.style.display = q ? 'none' : '';
        visibleInSection = false;
        return;
      }
      const match = !q || node.textContent.toLowerCase().includes(q);
      node.style.display = match ? '' : 'none';
      if (match) {
        visibleInSection = true;
        if (q) {
          let prev = node.previousElementSibling;
          while (prev) {
            if (prev.classList.contains('cat')) { prev.style.display = ''; break; }
            prev = prev.previousElementSibling;
          }
        }
      }
    });
    if (q) {
      nodes.forEach(node => {
        if (!node.classList.contains('cat')) return;
        let next = node.nextElementSibling;
        let has = false;
        while (next && !next.classList.contains('cat')) {
          if (next.style.display !== 'none') has = true;
          next = next.nextElementSibling;
        }
        node.style.display = has ? '' : 'none';
      });
    }
  }

  function switchTab(next) {
    if (!next || tab === next) return;
    tab = next;
    if (next !== 'tune') call('setTab', next);
    render();
    $('main').scrollTop = 0;
    if (next === 'apps') scheduleIcons();
  }

  function refresh() {
    call('state');
  }

  /* ---------- sheets ---------- */

  function openSheet(html) {
    const sheet = $('sheet');
    if (!sheet.classList.contains('open')) sheetTrigger = document.activeElement;
    sheet.hidden = false;
    sheet.classList.add('open');
    sheet.innerHTML = html;
    $('overlay').hidden = false;
    $('app').inert = true;
    const close = sheet.querySelector('[data-action="close-sheet"]');
    if (close) close.focus();
  }

  function closeSheet() {
    const sheet = $('sheet');
    if (!sheet.classList.contains('open')) return;
    sheet.classList.remove('open');
    $('overlay').hidden = true;
    sheet.hidden = true;
    $('app').inert = false;
    if (sheetTrigger && sheetTrigger.isConnected) sheetTrigger.focus();
    sheetTrigger = null;
  }

  function openThemeSheet() {
    pendingTheme = state.theme;
    themeGroup = (THEMES.find(t => t.id === state.theme) || {}).group || 'styles';
    renderThemeSheet();
  }

  function renderThemeSheet() {
    const groups = [['styles', 'Стили'], ['system', 'Системная'], ['light', 'Светлая'], ['dark', 'Тёмная']];
    const visible = THEMES.filter(t => t.group === themeGroup);
    openSheet(`
      <div class="sheet-head">
        <h3 id="sheetTitle">Внешний вид</h3>
        <button class="icon-btn" data-action="close-sheet" aria-label="Закрыть">✕</button>
      </div>
      <div class="segmented small" id="themeTabs">
        ${groups.map(([g, label]) => `<button data-group="${g}" class="${g === themeGroup ? 'active' : ''}">${label}</button>`).join('')}
      </div>
      <div class="theme-grid">
        ${visible.map(t => `
          <button class="theme-item ${t.id === pendingTheme ? 'selected' : ''}" data-action="pick-theme" data-theme="${t.id}">
            <span class="preview" style="--pbg:${t.bg};--pac:${t.accent}">
              <span class="preview-dot"></span>
            </span>
            <span class="name">${esc(t.name)}</span>
          </button>`).join('')}
      </div>
      <div class="set-row no-border">
        <span class="grow"><span class="title">Анимации темы</span>
        <span class="sub">Появление, нажатия, кнопка питания</span></span>
        <button class="switch ${bool(state.animations) ? 'on' : ''}" data-action="switch"
                data-key="theme_animations" data-value="${bool(state.animations)}"></button>
      </div>
      <button class="btn primary wide" data-action="apply-theme">Применить · ${esc((THEMES.find(t => t.id === pendingTheme) || {}).name || '')}</button>
      <div class="sheet-gap"></div>`);
  }

  function openStrategySheet() {
    const items = state.strategies || [];
    openSheet(`
      <div class="sheet-head">
        <h3 id="sheetTitle">Стратегия</h3>
        <button class="icon-btn" data-action="close-sheet" aria-label="Закрыть">✕</button>
      </div>
      <div class="list sheet-list">
        ${items.length ? items.map(s => `
          <button class="row-card strategy ${s.cmd === state.strategyCmd ? 'selected' : ''}"
                  data-action="strategy" data-cmd="${esc(s.cmd)}">
            <span class="grow"><span class="title">${esc(s.name || 'Без названия')}</span>
            <span class="sub mono">${esc(s.cmd)}</span></span>
            <span class="mark">${s.cmd === state.strategyCmd ? '✓' : ''}</span>
          </button>`).join('') : '<div class="empty"><p>Стратегий пока нет</p></div>'}
      </div>
      <button class="btn ghost wide" data-action="open" data-screen="editor">Открыть редактор</button>
      <div class="sheet-gap"></div>`);
  }

  function openLicense() {
    openSheet(`
      <div class="sheet-head">
        <h3 id="sheetTitle">Лицензия</h3>
        <button class="icon-btn" data-action="close-sheet" aria-label="Закрыть">✕</button>
      </div>
      <div class="license">
        <p><b>ByeDPI Android</b> распространяется по лицензии
        <b>GNU General Public License v3.0</b>.</p>
        <p class="muted">Вы можете использовать, изучать, изменять и распространять код
        на условиях GPL-3.0. Полный текст лицензии — в файле LICENSE проекта.</p>
      </div>
      <button class="btn ghost wide" data-action="open-url" data-url="https://www.gnu.org/licenses/gpl-3.0.html">
        Открыть текст лицензии</button>
      <div class="sheet-gap"></div>`);
  }

  /* ---------- events ---------- */

  document.addEventListener('click', (e) => {
    const tabBtn = e.target.closest('#tabbar .tab');
    if (tabBtn) { switchTab(tabBtn.dataset.tab); return; }

    if (e.target.closest('#btnSettings')) { switchTab('settings'); return; }
    if (e.target.closest('#powerBtn')) {
      const power = $('powerBtn');
      if (power.disabled) return;
      power.disabled = true;
      power.classList.add('busy');
      call('toggle');
      setTimeout(() => {
        power.disabled = false;
        power.classList.remove('busy');
        refresh();
      }, 650);
      return;
    }
    if (e.target.closest('#homeStrategy') || e.target.closest('[data-action="strategy-sheet"]')) {
      openStrategySheet(); return;
    }
    if (e.target.closest('#themeCard')) { openThemeSheet(); return; }

    const themeTab = e.target.closest('#themeTabs button');
    if (themeTab) { themeGroup = themeTab.dataset.group; renderThemeSheet(); return; }

    const act = e.target.closest('[data-action]');
    if (!act) return;
    const action = act.dataset.action;

    if (action === 'close-sheet') { closeSheet(); return; }
    if (action === 'back') {
      switchTab(tab === 'tune' || tab === 'editor' ? 'strategies' : 'home');
      return;
    }
    if (action === 'apply-best' || action === 'apply-row' || action === 'apply-strategy' || action === 'strategy') {
      const cmd = act.dataset.cmd;
      if (!cmd) return;
      if (action === 'strategy') closeSheet();
      if (normCmd(cmd) !== normCmd(state.strategyCmd)) {
        if (tuneState && tuneState.running) return call('toast', 'Дождитесь окончания проверки');
        call('applyStrategy', cmd);
        call('toast', 'Стратегия применена');
      }
      return;
    }
    if (action === 'pick-theme') {
      pendingTheme = act.dataset.theme;
      renderThemeSheet(); return;
    }
    if (action === 'apply-theme') {
      call('setPref', 'app_theme', pendingTheme);
      closeSheet(); return;
    }
    if (action === 'start-tune') {
      switchTab('strategies');
      setTimeout(refresh, 700);
      return;
    }
    if (action === 'open') {
      const screen = act.dataset.screen;
      closeSheet();
      if (screen === 'apps') { switchTab('apps'); return; }
      if (screen === 'test') { switchTab('strategies'); return; }
      if (screen === 'editor') { switchTab('editor'); return; }
      if (screen === 'appearance') { openThemeSheet(); return; }
      call('open', screen); return;
    }
    if (action === 'preset') {
      editorDraft = act.dataset.cmd || '';
      $('cmdInput').value = editorDraft;
      return;
    }
    if (action === 'dns-custom') {
      $('dnsCustom').hidden = false;
      $('dnsInput').value = state.dnsIp || '';
      $('dnsInput').focus();
      return;
    }
    if (action === 'license') { closeSheet(); openLicense(); return; }
    if (action === 'open-url') {
      call('openUrl', act.dataset.url); return;
    }
    if (action === 'mode') {
      call('setPref', 'byedpi_mode', act.dataset.mode);
      setTimeout(refresh, 150); return;
    }
    if (action === 'dns') {
      call('setPref', 'dns_ip', act.dataset.ip);
      setTimeout(refresh, 150); return;
    }
    if (action === 'switch') {
      const next = act.dataset.value !== 'true';
      act.dataset.value = String(next);
      act.setAttribute('aria-checked', String(next));
      act.classList.toggle('on', next);
      call('setPref', act.dataset.key, String(next));
      if (act.dataset.key === 'theme_animations' && state) {
        state.animations = next;
        document.body.classList.toggle('no-anim', !next);
      }
      setTimeout(refresh, 200); return;
    }
    if (action === 'app') {
      const draft = editAppFilter();
      const pkg = act.dataset.pkg;
      if (draft.mode === 'disable') draft.mode = 'whitelist';
      if (draft.packages.has(pkg)) draft.packages.delete(pkg);
      else draft.packages.add(pkg);
      renderApps();
    }
  });

  document.addEventListener('click', (e) => {
    if (e.target.id === 'overlay') closeSheet();
  });
  document.addEventListener('keydown', (event) => {
    if (event.key === 'Escape' && $('sheet').classList.contains('open')) {
      event.preventDefault();
      closeSheet();
    }
  });

  $('appsApply').addEventListener('click', () => {
    if (!appsDraft || $('appsApply').disabled) return;
    $('appsApply').disabled = true;
    call('setApps', JSON.stringify(Array.from(appsDraft.packages)), appsDraft.mode);
  });

  document.querySelectorAll('#appsMode button').forEach(btn => btn.addEventListener('click', () => {
    editAppFilter().mode = btn.dataset.mode;
    renderApps();
  }));

  const QUICK_APPS = {
    tiktok: ['com.zhiliaoapp.musically', 'com.zhiliaoapp.musically.go', 'com.ss.android.ugc.trill'],
    telegram: ['org.telegram.messenger', 'org.telegram.messenger.web', 'org.thunderdog.challegram'],
    youtube: ['com.google.android.youtube', 'com.google.android.apps.youtube.music'],
    '2gis': ['ru.dublgis.dgismobile'],
    anixart: ['com.swiftsoft.anixartd', 'com.swiftsoft.anixart']
  };
  document.querySelectorAll('[data-quick]').forEach(chip => chip.addEventListener('click', () => {
    const pkgs = QUICK_APPS[chip.dataset.quick] || [];
    const installed = pkgs.filter(pkg => loadApps().some(app => app.pkg === pkg));
    if (!installed.length) {
      call('toast', 'Приложение не установлено');
      return;
    }
    const draft = editAppFilter();
    if (draft.mode === 'disable') draft.mode = 'whitelist';
    const allSelected = installed.every(pkg => draft.packages.has(pkg));
    installed.forEach(pkg => {
      if (allSelected) draft.packages.delete(pkg);
      else draft.packages.add(pkg);
    });
    renderApps();
  }));

  $('appsSearch').addEventListener('input', (e) => {
    shownApps = pageSize;
    appsQuery = e.target.value || '';
    renderApps();
  });

  if (!appObserver) $('main').addEventListener('scroll', scheduleIcons, { passive: true });

  $('tuneStart').addEventListener('click', () => call('startTune'));
  $('tuneStop').addEventListener('click', () => call('stopTune'));

  $('tiktokStart').addEventListener('click', () => {
    call('startTikTokTune');
  });
  $('recheckBest').addEventListener('click', () => call('recheckBest'));
  $('copyTestLog').addEventListener('click', () => call('copyTestLog'));

  $('inlineStart').addEventListener('click', () => {
    call('startTune');
    if (tuneState) { tuneState.running = true; renderInlineTune(); }
    setTimeout(refresh, 600);
  });
  $('inlineStop').addEventListener('click', () => {
    call('stopTune');
    if (tuneState) { tuneState.stopping = true; renderInlineTune(); }
    setTimeout(refresh, 600);
  });

  $('dnsSave').addEventListener('click', () => {
    const ip = $('dnsInput').value.trim();
    if (ip) call('setPref', 'dns_ip', ip);
    $('dnsCustom').hidden = true;
    refresh();
  });

  $('cmdApply').addEventListener('click', () => {
    const cmd = $('cmdInput').value.trim();
    if (!cmd) { call('toast', 'Команда пустая'); return; }
    editorDraft = null;
    call('setCmd', cmd);
    call('toast', 'Команда применена');
    setTimeout(refresh, 300);
  });
  $('cmdInput').addEventListener('input', () => { editorDraft = $('cmdInput').value; });
  $('cmdClear').addEventListener('click', () => {
    editorDraft = '';
    $('cmdInput').value = editorDraft;
  });
  $('cmdPaste').addEventListener('click', () => {
    call('clipboard');
  });

  $('settingsSearch').addEventListener('input', applySettingsSearch);

  /* ---------- boot ---------- */

  function boot() {
    if (!bridge()) {
      appsLoading = false;
      applyState(demoState(), true);
    }
    window.UI.ready = true;
  }

  let tuneQueued = false;
  let wasTuning = false;

  window.UI = {
    refresh: (s) => applyState(s, !state),
    paste: text => {
      if (!text) return call('toast', 'Буфер обмена пуст');
      editorDraft = text;
      $('cmdInput').value = text;
    },
    tune: (raw) => {
      const previouslyLoaded = tuneState?.loaded;
      try { tuneState = typeof raw === 'string' ? JSON.parse(raw) : raw; }
      catch (e) { console.error(e); return; }
      const runningNow = !!tuneState.running;
      // Once the run finishes, pull the saved state so the picker shows the
      // final percentages and the winning strategy without a manual refresh.
      if (!runningNow && (wasTuning || (tuneState.loaded && !previouslyLoaded))) setTimeout(refresh, 150);
      wasTuning = runningNow;
      if (tuneQueued || (tab !== 'strategies' && tab !== 'tune')) return;
      tuneQueued = true;
      setTimeout(() => {
        tuneQueued = false;
        if (tab === 'tune') renderTune();
        else if (tab === 'strategies') {
          renderStrategies();
          renderInlineTune();
        }
      }, 300);
    },
    apps: raw => {
      appsCache = JSON.parse(raw);
      appsLoading = false;
      renderedQuery = null;
      if (tab === 'apps') renderApps();
    },
    icons: raw => {
      Object.entries(JSON.parse(raw)).forEach(([pkg, src]) => {
        const icon = src || PIXEL;
        icons.set(pkg, icon);
        if (icons.size > 128) icons.delete(icons.keys().next().value);
        visibleIcons.delete(pkg);
        const row = appRows.get(pkg);
        if (row) {
          if (appObserver) appObserver.unobserve(row);
          row.querySelector('img').src = icon;
        }
      });
      iconsPending = false;
      scheduleIcons();
    },
    back: () => {
      if ($('sheet').classList.contains('open')) { closeSheet(); return true; }
      if (tab === 'tune' || tab === 'editor') { switchTab('strategies'); return true; }
      if (tab !== 'home') { switchTab('home'); return true; }
      return false;
    }
  };

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', boot);
  } else {
    boot();
  }
})();
