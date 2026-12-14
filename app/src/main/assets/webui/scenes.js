/* Per-theme presentation helpers: the hero of the home screen and the small labels
   (ranks, verdicts, captions) that the style mockups show in strategy and app lists.
   Pure functions returning HTML strings; app.js decides when to call them. */
(function () {
  'use strict';

  const POW = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" ' +
    'stroke-linecap="round"><path d="M12 3.2v8.6"/><path d="M6.7 6.8a7.6 7.6 0 1 0 10.6 0"/></svg>';

  const HERO_THEMES = new Set([
    'dotmatrix', 'sigma', 'impact', 'win98', 'doge', 'pixel', 'bricks',
    'tuner', 'metro', 'stamp', 'orbit', 'flow', 'gauge'
  ]);

  const pctOf = (s) => Math.max(0, Math.min(100, Math.round(
    s && s.best && s.best.percent != null ? s.best.percent : 0)));

  /* ---- bricks wall: 6 x 7, the gap in the middle opens when the bypass is on ---- */
  function wall(on) {
    const colors = ['r', 'b', 'y', 'g'];
    let h = '';
    for (let r = 0; r < 7; r++) {
      for (let c = 0; c < 6; c++) {
        const hole = on && r >= 1 && r <= 4 && c >= 2 && c <= 3;
        h += `<i class="${hole ? 'hole' : colors[(r * 2 + c + (r % 2)) % 4]}"></i>`;
      }
    }
    return h;
  }

  function tunerDial(on) {
    let ticks = '';
    for (let i = 0; i <= 40; i++) {
      const x = 22 + i * 7.9;
      const long = i % 5 === 0;
      ticks += `<line x1="${x}" y1="${long ? 34 : 38}" x2="${x}" y2="46" />`;
      if (long) ticks += `<text x="${x}" y="64" text-anchor="middle">${80 + i}</text>`;
    }
    const needle = on ? 22 + 29 * 7.9 : 22 + 1.5 * 7.9;
    return `<svg class="dial" viewBox="0 0 360 110">${ticks}` +
      `<line class="needle" x1="${needle}" y1="22" x2="${needle}" y2="98" />` +
      `<circle class="needle-dot" cx="${needle}" cy="98" r="4"/>` +
      `<text class="brand-t" x="180" y="92" text-anchor="middle">ByeByeDPI · обход блокировок</text></svg>`;
  }

  function flowWaves(on) {
    let p = '';
    for (let i = 0; i < 12; i++) {
      const y = 18 + i * 18;
      const amp = on ? 9 * (0.4 + 0.6 * Math.sin((i / 11) * Math.PI)) : 0;
      const d = on
        ? `M0 ${y} C 45 ${y - amp}, 90 ${y - amp}, 135 ${y} S 225 ${y + amp}, 270 ${y} S 315 ${y - amp}, 360 ${y}`
        : `M0 ${y} L 360 ${y}`;
      p += `<path d="${d}" style="opacity:${0.35 + i * 0.05}"/>`;
    }
    return `<svg class="waves" viewBox="0 0 360 232" preserveAspectRatio="none">${p}</svg>`;
  }

  const HERO = {
    dotmatrix: (on) =>
      `<span class="dm"><span class="dm-hole">${POW}</span></span>`,

    sigma: (on, s) =>
      `<span class="sg"><b>Σ</b></span>` +
      `<span class="sg-bars"><span><em>ПОДКЛЮЧЕНИЕ</em><u>${on ? 'ВКЛ' : 'ВЫКЛ'}</u></span>` +
      `<span class="sg-track"><i style="width:${on ? 100 : 0}%"></i></span>` +
      `<span><em>HTTP 2xx</em><u>${s.best && s.best.total ? pctOf(s) + "%" : "—"}</u></span>` +
      `<span class="sg-track gold"><i style="width:${pctOf(s)}%"></i></span></span>`,

    impact: (on) => `<span class="im">${on ? '😎' : '😭'}</span>` +
      `<span class="im-btn">${on ? '■ ВЫКЛЮЧИТЬ ОБХОД' : '⏻ ВКЛЮЧИТЬ ОБХОД'}</span>`,

    win98: (on, s) =>
      `<span class="w98"><span class="w98-bar"><b>ByeByeDPI.exe</b><u>×</u></span>` +
      `<span class="w98-body"><span class="w98-ico ${on ? 'info' : 'stop'}">${on ? 'i' : ''}</span>` +
      `<span class="w98-msg">${on
        ? 'Подключение активно.<br>Проверьте нужный сайт.'
        : 'Соединение отключено.<br><br>Запустить ByeByeDPI?'}</span></span>` +
      `<span class="w98-btns"><u>${on ? 'Отключить' : 'Подключить'}</u></span></span>`,

    doge: (on) =>
      `<span class="dg-words">${on
        ? '<i style="--x:6%;--y:4%;--r:-6deg;--c:#2f6fe0">wow</i><i style="--x:52%;--y:2%;--r:5deg;--c:#e8383d">такой обход</i>' +
          '<i style="--x:10%;--y:15%;--r:-4deg;--c:#1f9e5b">очень разблокировано</i>' +
          '<i style="--x:58%;--y:80%;--r:4deg;--c:#b04de0">много скорость</i><i style="--x:2%;--y:88%;--r:-5deg;--c:#e8a21a">вау TikTok</i>'
        : '<i style="--x:6%;--y:4%;--r:-6deg;--c:#2f6fe0">wow</i><i style="--x:46%;--y:2%;--r:5deg;--c:#e8383d">такая блокировка</i>' +
          '<i style="--x:8%;--y:15%;--r:-4deg;--c:#b04de0">очень грусть</i>' +
          '<i style="--x:56%;--y:80%;--r:4deg;--c:#1f9e5b">много тишина</i><i style="--x:0%;--y:88%;--r:-5deg;--c:#f07a1a">нужен обход</i>'}</span>` +
      `<span class="dg-btn">${POW}</span>`,

    pixel: (on, s) =>
      `<span class="px-view"><span class="px-sky"><i class="px-hero"></i>${on ? '' : '<i class="px-tower"></i>'}</span>` +
      `<span class="px-ground"></span></span>` +
      `<span class="px-btn">${on ? '■ STOP' : '▶ START'}</span>` +
      `<span class="px-sig"><i style="width:${pctOf(s)}%"></i></span>` +
      `<small class="px-cap">SIGNAL ${on ? pctOf(s) : 0}%</small>`,

    bricks: (on) =>
      `<span class="wall">${wall(on)}</span>` +
      `<span class="br-btn">${POW}<em>${on ? 'Закрыть проход' : 'Пробить стену'}</em></span>`,

    tuner: (on, s) =>
      `<span class="tn-dial">${tunerDial(on)}</span>` +
      `<span class="tn-led">${on ? (s.proxy || '127.0.0.1:1080') : '-- --- --- ---'}<b>${on ? 'ON' : 'OFF'}</b></span>` +
      `<span class="tn-knob ${on ? 'on' : ''}"><i></i>${POW}</span>`,

    metro: (on, s) =>
      `<span class="mt-line"><span class="mt-st"><i></i><b>Телефон</b><small>${s.network} · ${s.filterMode === 'whitelist' ? 'выбрано ' + s.selectedCount : s.filterMode === 'blacklist' && s.selectedCount ? 'кроме ' + s.selectedCount : 'все приложения'}</small></span>` +
      `<span class="mt-st mid"><i>${on ? '▶▶' : ''}</i><b>ByeByeDPI</b><small>${s.proxy || '127.0.0.1:1080'}</small></span>` +
      `<span class="mt-st"><i></i><b>Интернет</b><small>${on ? 'подключено' : 'отключено'}</small></span></span>` +
      `<span class="mt-btn"><i></i>${on ? 'Закрыть линию' : 'Открыть линию'}</span>`,

    stamp: (on, s) => {
      const d = new Date();
      const date = String(d.getDate()).padStart(2, '0') + '.' + String(d.getMonth() + 1).padStart(2, '0') + '.' + d.getFullYear();
      return on
        ? `<span class="sp on"><b>РАЗРЕШЕНО</b><small>${s.runMode === 'proxy' ? 'SOCKS5' : 'VPN'} · ${date}</small><i>★ ★ ★</i></span><span class="sp-btn">СНЯТЬ ПЕЧАТЬ</span>`
        : '<span class="sp"><em>здесь печать</em></span><span class="sp-btn">ПОСТАВИТЬ ПЕЧАТЬ</span>';
    },

    orbit: (on) =>
      `<span class="ob"><i class="r1"></i><i class="r2"></i>` +
      `<i class="sat a"></i><i class="sat b"></i><i class="sat c"></i><i class="sat d"></i>` +
      `<span class="ob-core">${POW}</span></span>`,

    flow: (on) => `<span class="fl">${flowWaves(on)}</span><span class="fl-btn">${POW}<em>${on ? 'Остановить' : 'Запустить поток'}</em></span>`,

    gauge: (on) =>
      `<span class="gg-panel ${on ? 'on' : ''}"></span>` +
      `<span class="gg-lever ${on ? 'on' : ''}"><em>${on ? 'ЗАКРЫТЬ' : 'ОТКРЫТЬ'}</em><i>${POW}</i></span>`
  };

  /* ---- ranks and verdicts ---- */
  const SIGMA = ['СИГМА', 'БЕТА', 'ОМЕГА', 'NPC'];
  const PIXEL = ['1ST', '2ND', '3RD'];
  const IMPACT = (p) => p >= 90 ? ['ЭТО ХОРОШО', 'good'] : p >= 60 ? ['ТАК СЕБЕ', 'mid']
    : p > 0 ? ['ПЛОХО', 'bad'] : ['ОЧЕНЬ ПЛОХО', 'worst'];
  const DOGE = (p) => p >= 90 ? 'очень хорошо' : p >= 60 ? 'такое себе' : 'грусть';

  window.Scenes = {
    titles: {
      orbit: ['Орбита пуста', 'Орбита активна'], flow: ['Поток остановлен', 'Поток идёт'],
      stamp: ['Пропуск не оформлен', 'Доступ разрешён'], metro: ['Линия закрыта', 'Линия открыта'],
      tuner: ['Эфир заглушён', 'Станция найдена'], bricks: ['Стена на месте', 'Стена пробита'],
      pixel: ['WALL AHEAD', 'LEVEL CLEAR!'], doge: ['Не подключено', 'Подключено!!'],
      impact: ['КОГДА ОБХОД ВЫКЛЮЧЕН', 'НЕ СЕГОДНЯ'], sigma: ['ОБЫЧНЫЙ ЧЕЛОВЕК', 'СИГМА'],
      gauge: ['Доступ закрыт', 'Доступ открыт']
    },
    has: (theme) => HERO_THEMES.has(theme),
    hero: (theme, on, state) => (HERO[theme] ? HERO[theme](on, state || {}) : ''),

    /* small label in front of a strategy row */
    rank: (theme, i) => {
      if (theme === 'sigma') return SIGMA[i] || 'NPC';
      if (theme === 'pixel') return PIXEL[i] || (i + 1) + 'TH';
      if (theme === 'metro' || theme === 'bricks') return String.fromCharCode(65 + (i % 26));
      return '';
    },

    /* verdict text after the score */
    verdict: (theme, pct, tested) => {
      if (!tested) return '';
      if (theme === 'impact') return IMPACT(pct)[0];
      if (theme === 'doge') return DOGE(pct);
      if (theme === 'pixel') return '★'.repeat(Math.round(pct / 20)) + '☆'.repeat(5 - Math.round(pct / 20));
      return '';
    },
    verdictTone: (theme, pct) => (theme === 'impact' ? IMPACT(pct)[1] : ''),

    /* caption under an app name */
    appTag: (theme, selected) => {
      if (theme === 'sigma') return selected ? 'СОЮЗНИК' : 'ИГНОР';
      if (theme === 'doge') return selected ? '★ wow' : '';
      if (theme === 'bricks') return selected ? 'в стене' : 'снаружи';
      return '';
    }
  };
})();
