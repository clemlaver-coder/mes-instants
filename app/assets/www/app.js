(function () {
  'use strict';

  var KEY_CAT = 'mi_catalog_v1';
  var KEY_FAV = 'mi_favs_v1';
  var KEY_LIMIT = 'mi_limit_v1';

  var $ = function (s, r) { return (r || document).querySelector(s); };
  var $$ = function (s, r) { return Array.prototype.slice.call((r || document).querySelectorAll(s)); };

  var catalog = new Map();
  var favorites = new Set();
  var playing = null;
  var currentTab = 'library';
  var syncing = false;
  var online = true;
  var pendingDelete = null;
  var toastTimer = null;
  var updateInfo = null;
  var updateState = 'idle'; // idle | downloading | ready | permission
  var updatePercent = 0;
  var checkManual = false;
  var syncLimit = 100;

  function load() {
    try {
      var arr = JSON.parse(localStorage.getItem(KEY_CAT) || '[]');
      if (Array.isArray(arr)) {
        arr.forEach(function (s) {
          if (s && s.slug) catalog.set(s.slug, s);
        });
      }
    } catch (e) { catalog = new Map(); }
    try {
      var favs = JSON.parse(localStorage.getItem(KEY_FAV) || '[]');
      if (Array.isArray(favs)) favorites = new Set(favs);
    } catch (e) { favorites = new Set(); }
    try {
      var lim = parseInt(localStorage.getItem(KEY_LIMIT) || '100', 10);
      if (lim > 0) syncLimit = Math.min(1000, lim);
    } catch (e) { syncLimit = 100; }
  }

  function saveCatalog() {
    try { localStorage.setItem(KEY_CAT, JSON.stringify(Array.from(catalog.values()))); } catch (e) {}
  }

  function saveFavorites() {
    try { localStorage.setItem(KEY_FAV, JSON.stringify(Array.from(favorites))); } catch (e) {}
  }

  function hasNative() {
    return typeof window.Native !== 'undefined' && window.Native !== null;
  }

  // ------------------------------------------------------------------
  // Helpers
  // ------------------------------------------------------------------

  // Fallback colors when a sound has no color from MyInstants
  var PALETTES = [
    '#ff416c', '#7f00ff', '#00b09b', '#f7971e', '#00c6ff', '#f953c6',
    '#43cea2', '#fc4a1a', '#4776e6', '#11998e', '#ee0979', '#8e2de2',
    '#e52d27', '#2b5876', '#f857a6', '#1fa2ff'
  ];

  function hashStr(s) {
    var h = 0;
    for (var i = 0; i < s.length; i++) h = (h * 31 + s.charCodeAt(i)) >>> 0;
    return h;
  }

  function colorFor(s) {
    if (s && typeof s.color === 'string' && /^#[0-9a-fA-F]{3,8}$/.test(s.color)) return s.color;
    return PALETTES[hashStr(s.slug) % PALETTES.length];
  }

  function escapeHtml(s) {
    return String(s == null ? '' : s)
      .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  }

  function formatSize(bytes) {
    if (!bytes || bytes <= 0) return '0 Mo';
    var mb = bytes / (1024 * 1024);
    if (mb < 1) return Math.max(0.1, mb).toFixed(1).replace('.', ',') + ' Mo';
    if (mb < 10) return mb.toFixed(1).replace('.', ',') + ' Mo';
    return Math.round(mb) + ' Mo';
  }

  function plural(n, one, many) {
    return n + ' ' + (n > 1 ? many : one);
  }

  function toast(msg) {
    var el = $('#toast');
    el.textContent = msg;
    el.hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { el.hidden = true; }, 2800);
  }

  // ------------------------------------------------------------------
  // Render
  // ------------------------------------------------------------------

  var ICON_STAR = '<svg viewBox="0 0 24 24"><path d="M12 17.3l-5.6 3.3 1.5-6.3L3 10.2l6.5-.6L12 3.6l2.5 6 6.5.6-4.9 4.1 1.5 6.3z" fill="currentColor"/></svg>';
  var ICON_DEL = '<svg viewBox="0 0 24 24"><path d="M9 3h6l1 2h4v2H4V5h4l1-2zm-3 6h12l-1 12H7L6 9zm4 2v8h2v-8h-2zm4 0v8h2v-8h-2z" fill="currentColor"/></svg>';

  function instantHtml(s, showDelete) {
    var c = colorFor(s);
    var fav = favorites.has(s.slug);
    var isPlaying = playing === s.slug;
    return '' +
      '<div class="instant' + (isPlaying ? ' playing' : '') + '" data-slug="' + escapeHtml(s.slug) + '">' +
        '<button class="gel" type="button" data-action="play" style="--c:' + c + '" aria-label="Jouer ' + escapeHtml(s.title) + '">' +
          '<span class="gel-shadow"></span>' +
          '<span class="gel-color"></span>' +
          '<span class="gel-sprite"></span>' +
        '</button>' +
        '<a class="instant-title" data-action="play" role="button">' + escapeHtml(s.title) + '</a>' +
        '<div class="instant-actions">' +
          '<button class="mini' + (fav ? ' on' : '') + '" type="button" data-action="fav" aria-label="Ajouter aux favoris">' + ICON_STAR + '</button>' +
          (showDelete ? '<button class="mini" type="button" data-action="del" aria-label="Supprimer">' + ICON_DEL + '</button>' : '') +
        '</div>' +
      '</div>';
  }

  function renderLibrary() {
    var filter = ($('#libFilter').value || '').trim().toLowerCase();
    var all = Array.from(catalog.values()).sort(function (a, b) {
      return (b.addedAt || 0) - (a.addedAt || 0);
    });
    var list = filter ? all.filter(function (s) {
      return (s.title || '').toLowerCase().indexOf(filter) !== -1 ||
             (s.slug || '').toLowerCase().indexOf(filter) !== -1;
    }) : all;

    var grid = $('#libGrid');
    var empty = $('#libEmpty');
    grid.innerHTML = list.map(function (s) { return instantHtml(s, true); }).join('');
    grid.hidden = false;

    if (all.length === 0) {
      empty.hidden = false;
      empty.querySelector('.empty-title').textContent = 'Aucun son enregistré';
      empty.querySelector('.empty-text').innerHTML = "Ouvrez l'onglet <b>Découvrir</b> pour synchroniser les boutons du serveur MyInstants. Ils resteront disponibles même sans connexion.";
      empty.querySelector('.btn').hidden = false;
      grid.hidden = true;
    } else if (list.length === 0) {
      empty.hidden = false;
      empty.querySelector('.empty-title').textContent = 'Aucun résultat';
      empty.querySelector('.empty-text').textContent = 'Aucun son ne correspond à « ' + filter + ' ».';
      empty.querySelector('.btn').hidden = true;
      grid.hidden = true;
    } else {
      empty.hidden = true;
    }

    $('#libCount').textContent = plural(all.length, 'son', 'sons');
    var size = hasNative() ? Number(Native.cacheSize()) : 0;
    $('#libSize').textContent = formatSize(size) + ' enregistrés sur le téléphone';
  }

  function renderFavorites() {
    var list = Array.from(catalog.values())
      .filter(function (s) { return favorites.has(s.slug); })
      .sort(function (a, b) { return (b.addedAt || 0) - (a.addedAt || 0); });

    $('#favGrid').innerHTML = list.map(function (s) { return instantHtml(s, true); }).join('');
    $('#favEmpty').hidden = list.length > 0;
    $('#favGrid').hidden = list.length === 0;
    $('#favCount').textContent = plural(list.length, 'favori', 'favoris');
  }

  function renderPlayer() {
    var el = $('#player');
    var app = $('.app');
    if (playing && catalog.has(playing)) {
      var s = catalog.get(playing);
      $('#playerTitle').textContent = s.title;
      el.style.setProperty('--pc', colorFor(s));
      el.hidden = false;
      app.classList.add('has-player');
    } else {
      el.hidden = true;
      app.classList.remove('has-player');
    }
  }

  function updatePlayingTiles() {
    $$('.instant').forEach(function (t) {
      var on = t.getAttribute('data-slug') === playing;
      t.classList.toggle('playing', on);
    });
  }

  function renderAll() {
    renderLibrary();
    renderFavorites();
    renderPlayer();
  }

  // ------------------------------------------------------------------
  // Network status
  // ------------------------------------------------------------------

  function checkOnline() {
    online = hasNative() ? !!Native.isOnline() : navigator.onLine !== false;
    var chip = $('#netChip');
    chip.classList.toggle('offline', !online);
    $('#netLabel').textContent = online ? 'En ligne' : 'Hors ligne';
    $('#offlineWarn').hidden = online;
    var btns = [$('#searchBtn'), $('#trendBtn')];
    btns.forEach(function (b) { if (b) b.disabled = !online || syncing; });
    return online;
  }

  // ------------------------------------------------------------------
  // Tabs
  // ------------------------------------------------------------------

  function showTab(tab) {
    currentTab = tab;
    $$('.view').forEach(function (v) { v.classList.remove('active'); });
    var view = $('#view-' + tab);
    if (view) view.classList.add('active');
    $$('.nav-btn').forEach(function (b) { b.classList.toggle('active', b.getAttribute('data-tab') === tab); });
    $('#main').scrollTop = 0;
    if (tab === 'library') renderLibrary();
    if (tab === 'favorites') renderFavorites();
    if (tab === 'discover') checkOnline();
  }

  // ------------------------------------------------------------------
  // Playback
  // ------------------------------------------------------------------

  function onTileClick(e) {
    var btn = e.target.closest('[data-action]');
    if (!btn) return;
    var inst = btn.closest('.instant');
    if (!inst) return;
    var slug = inst.getAttribute('data-slug');
    var sound = catalog.get(slug);
    if (!sound) return;
    var action = btn.getAttribute('data-action');

    if (action === 'play') {
      if (!hasNative()) { toast('Lecture indisponible.'); return; }
      if (playing === slug) {
        Native.stop();
        return;
      }
      var res = Native.play(slug);
      if (res !== 'ok') {
        toast('Son introuvable. Synchronisez-le à nouveau.');
        renderLibrary();
      }
    } else if (action === 'fav') {
      if (favorites.has(slug)) favorites.delete(slug); else favorites.add(slug);
      saveFavorites();
      renderLibrary();
      renderFavorites();
    } else if (action === 'del') {
      pendingDelete = slug;
      $('#modalText').textContent = '« ' + sound.title + ' » sera retiré de votre téléphone. Vous pourrez le synchroniser à nouveau.';
      $('#modal').hidden = false;
    }
  }

  function confirmDelete() {
    var slug = pendingDelete;
    pendingDelete = null;
    $('#modal').hidden = true;
    if (!slug) return;
    if (hasNative()) Native.deleteSound(slug);
    catalog.delete(slug);
    favorites.delete(slug);
    saveCatalog();
    saveFavorites();
    if (playing === slug) playing = null;
    renderAll();
    toast('Son supprimé.');
  }

  // ------------------------------------------------------------------
  // Sync
  // ------------------------------------------------------------------

  function setSyncButtons() {
    [$('#searchBtn'), $('#trendBtn')].forEach(function (b) { if (b) b.disabled = !online || syncing; });
  }

  function markLimitButtons() {
    $$('#limitChoices .limit-btn').forEach(function (b) {
      b.classList.toggle('active', Number(b.getAttribute('data-limit')) === syncLimit);
    });
  }

  function renderLimits() {
    markLimitButtons();
    var inp = $('#limitInput');
    if (inp) inp.value = String(syncLimit);
  }

  function saveLimit(n) {
    syncLimit = n;
    try { localStorage.setItem(KEY_LIMIT, String(n)); } catch (e) {}
  }

  function setLimit(n) {
    if (!n || n <= 0) return;
    saveLimit(Math.min(1000, Math.round(n)));
    renderLimits();
  }

  function startSync(mode, query) {
    if (syncing) return;
    if (!hasNative()) { toast('Synchronisation indisponible.'); return; }
    if (!checkOnline()) { toast('Hors connexion : impossible de synchroniser.'); return; }
    if (mode === 'search' && (!query || !query.trim())) {
      toast('Entrez un mot-clé à rechercher.');
      $('#searchInput').focus();
      return;
    }
    syncing = true;
    setSyncButtons();
    $('#syncBox').hidden = false;
    $('#syncTitle').textContent = mode === 'search' ? 'Recherche « ' + query.trim() + ' »' : 'Synchronisation des tendances';
    $('#syncText').textContent = 'Connexion à MyInstants…';
    $('#syncBar').style.width = '2%';
    Native.sync(mode, query ? query.trim() : '', syncLimit || 100);
  }

  function onProgress(d) {
    if (!d) return;
    if (d.phase === 'fetch') {
      var pct = d.pages ? Math.round((d.page - 1) / d.pages * 20) : 2;
      $('#syncBar').style.width = Math.max(2, pct) + '%';
      $('#syncText').textContent = 'Lecture de MyInstants… page ' + d.page + '/' + d.pages;
    } else {
      var total = d.total || 1;
      var pct2 = 20 + Math.round(d.done / total * 80);
      $('#syncBar').style.width = Math.min(100, pct2) + '%';
      $('#syncText').textContent = 'Téléchargement pour le hors ligne… ' + d.done + '/' + d.total;
    }
  }

  function finishSync(d) {
    syncing = false;
    $('#syncBox').hidden = true;
    setSyncButtons();
    if (!d) { renderAll(); return; }
    var added = 0;
    (d.sounds || []).forEach(function (s) {
      if (!s || !s.slug) return;
      var old = catalog.get(s.slug);
      if (!old) added++;
      catalog.set(s.slug, {
        slug: s.slug,
        title: s.title || s.slug,
        mp3: s.mp3 || '',
        color: s.color || (old && old.color) || '',
        addedAt: old && old.addedAt ? old.addedAt : Date.now()
      });
    });
    saveCatalog();
    if (playing && !catalog.has(playing)) playing = null;
    renderAll();

    if (d.cancelled) {
      toast('Synchronisation annulée' + (d.cached ? ' • ' + plural(d.cached, 'son disponible', 'sons disponibles') : '.'));
    } else if (d.cached === 0) {
      toast('Aucun son n\'a pu être téléchargé. Réessayez.');
    } else {
      var msg = plural(d.cached, 'son disponible', 'sons disponibles') + ' hors ligne';
      if (added > 0) msg += ' (' + plural(added, 'nouveau', 'nouveaux') + ')';
      if (d.failed > 0) msg += ' • ' + d.failed + ' échec' + (d.failed > 1 ? 's' : '');
      toast(msg);
    }
  }

  // ------------------------------------------------------------------
  // Mise à jour depuis GitHub
  // ------------------------------------------------------------------

  function appVersion() {
    try {
      if (hasNative() && Native.appVersion) return String(Native.appVersion());
    } catch (e) {}
    return '1.6';
  }

  function renderUpdate() {
    var verEl = $('#appVersion');
    if (verEl) verEl.textContent = 'Version ' + appVersion();
    var card = $('#updateCard');
    if (!card) return;
    if (!updateInfo || !updateInfo.version) {
      card.hidden = true;
      return;
    }
    card.hidden = false;
    $('#updateVersion').textContent = 'Version ' + updateInfo.version;
    var text = $('#updateText');
    var btn = $('#updateBtn');
    var browserBtn = $('#updateBrowserBtn');
    var bar = $('#updateBar');
    var showBar = false;
    if (updateState === 'downloading') {
      showBar = true;
      bar.style.width = Math.max(2, updatePercent) + '%';
      text.textContent = 'Téléchargement de la mise à jour… ' + Math.round(updatePercent) + ' %';
      btn.textContent = 'Téléchargement…';
      btn.disabled = true;
    } else if (updateState === 'ready') {
      text.textContent = 'Mise à jour téléchargée. Touchez Installer, puis confirmez.';
      btn.textContent = 'Installer';
      btn.disabled = false;
    } else if (updateState === 'permission') {
      text.textContent = 'Autorisez l\'installation depuis cette source dans les réglages, puis revenez ici et touchez Réessayer.';
      btn.textContent = 'Réessayer';
      btn.disabled = false;
    } else {
      text.textContent = 'La version ' + updateInfo.version + ' est disponible (vous avez la ' + appVersion() + '). Touchez « Mettre à jour ». Si rien ne se passe, touchez « Ouvrir dans le navigateur ».';
      btn.textContent = 'Mettre à jour';
      btn.disabled = false;
    }
    if (browserBtn) browserBtn.hidden = updateState === 'downloading';
    if (bar && bar.parentNode) bar.parentNode.hidden = !showBar;
  }

  function checkUpdate(manual) {
    checkManual = !!manual;
    if (!hasNative() || !Native.checkUpdate) {
      if (manual) toast('Vérification indisponible.');
      return;
    }
    if (!checkOnline()) {
      if (manual) toast('Hors connexion : impossible de vérifier la mise à jour.');
      return;
    }
    if (manual) toast('Recherche d\'une mise à jour…');
    Native.checkUpdate();
  }

  function onUpdateClick() {
    if (!updateInfo || !hasNative()) return;
    if (updateState === 'downloading') return;
    if (updateState === 'idle') {
      updateState = 'downloading';
      updatePercent = 0;
      renderUpdate();
      Native.downloadUpdate(updateInfo.version, updateInfo.url);
      return;
    }
    var res = Native.installUpdate();
    if (res === 'permission') {
      updateState = 'permission';
      renderUpdate();
    } else if (res !== 'ok') {
      updateState = 'idle';
      renderUpdate();
      toast('Mise à jour introuvable. Téléchargez-la à nouveau.');
    }
  }

  // ------------------------------------------------------------------
  // Native events
  // ------------------------------------------------------------------

  window.onNativeEvent = function (type, data) {
    if (type === 'progress') {
      onProgress(data);
    } else if (type === 'done') {
      finishSync(data);
    } else if (type === 'error') {
      syncing = false;
      $('#syncBox').hidden = true;
      setSyncButtons();
      toast((data && data.message) || 'Erreur de synchronisation.');
      renderAll();
    } else if (type === 'playing') {
      playing = data && data.slug ? data.slug : null;
      renderPlayer();
      updatePlayingTiles();
    } else if (type === 'stopped') {
      playing = null;
      renderPlayer();
      updatePlayingTiles();
    } else if (type === 'update') {
      var wasManual = checkManual;
      updateInfo = data || null;
      updateState = 'idle';
      renderUpdate();
      if (updateInfo && updateInfo.version) {
        toast('Mise à jour disponible : version ' + updateInfo.version);
        if (wasManual) {
          var card = $('#updateCard');
          if (card && card.scrollIntoView) {
            try { card.scrollIntoView({ behavior: 'smooth', block: 'center' }); } catch (e) { card.scrollIntoView(); }
          }
        }
      }
      checkManual = false;
    } else if (type === 'update-none') {
      if (checkManual) toast('Vous avez déjà la dernière version (' + appVersion() + ').');
      checkManual = false;
    } else if (type === 'update-error') {
      var wasDownloading = updateState === 'downloading';
      if (wasDownloading) updateState = updateInfo && updateInfo.version ? 'idle' : 'idle';
      renderUpdate();
      toast((data && data.message) || 'Mise à jour impossible.');
      checkManual = false;
    } else if (type === 'update-progress') {
      var total = data && data.total ? data.total : 0;
      var done = data && data.done ? data.done : 0;
      updatePercent = total > 0 ? Math.min(100, done / total * 100) : 0;
      if (updateState === 'downloading') renderUpdate();
    } else if (type === 'update-ready') {
      updateState = 'ready';
      renderUpdate();
      toast('Mise à jour téléchargée. Touchez Installer.');
    }
  };

  // ------------------------------------------------------------------
  // Init
  // ------------------------------------------------------------------

  function init() {
    load();

    $('#libGrid').addEventListener('click', onTileClick);
    $('#favGrid').addEventListener('click', onTileClick);

    $('#libFilter').addEventListener('input', renderLibrary);
    $('#searchInput').addEventListener('keydown', function (e) {
      if (e.key === 'Enter') { e.preventDefault(); startSync('search', $('#searchInput').value); }
    });
    $('#searchBtn').addEventListener('click', function () { startSync('search', $('#searchInput').value); });
    $('#trendBtn').addEventListener('click', function () { startSync('trending', ''); });
    var limitBox = $('#limitChoices');
    if (limitBox) {
      limitBox.addEventListener('click', function (e) {
        var b = e.target.closest('[data-limit]');
        if (b) setLimit(Number(b.getAttribute('data-limit')));
      });
    }
    var limitInput = $('#limitInput');
    if (limitInput) {
      limitInput.addEventListener('input', function () {
        var v = parseInt(limitInput.value, 10);
        if (!v || v < 1 || v > 1000) return;
        saveLimit(v);
        markLimitButtons();
      });
      limitInput.addEventListener('change', function () {
        var v = parseInt(limitInput.value, 10);
        if (!v || v < 1) v = 1;
        if (v > 1000) v = 1000;
        setLimit(v);
      });
    }
    renderLimits();
    $('#cancelBtn').addEventListener('click', function () {
      if (hasNative()) Native.cancelSync();
      $('#syncText').textContent = 'Annulation…';
    });

    $('#stopBtn').addEventListener('click', function () {
      if (hasNative()) Native.stop();
    });

    $('#modalCancel').addEventListener('click', function () {
      pendingDelete = null;
      $('#modal').hidden = true;
    });
    $('#modalOk').addEventListener('click', confirmDelete);
    $('#modal').addEventListener('click', function (e) {
      if (e.target === $('#modal')) { pendingDelete = null; $('#modal').hidden = true; }
    });

    $$('.nav-btn').forEach(function (b) {
      b.addEventListener('click', function () { showTab(b.getAttribute('data-tab')); });
    });
    $$('[data-goto]').forEach(function (b) {
      b.addEventListener('click', function () { showTab(b.getAttribute('data-goto')); });
    });

    window.addEventListener('online', checkOnline);
    window.addEventListener('offline', checkOnline);

    var updateBtn = $('#updateBtn');
    if (updateBtn) updateBtn.addEventListener('click', onUpdateClick);
    var updateBrowserBtn = $('#updateBrowserBtn');
    if (updateBrowserBtn) {
      updateBrowserBtn.addEventListener('click', function () {
        if (!updateInfo || !hasNative() || !Native.openUpdateBrowser) return;
        Native.openUpdateBrowser(updateInfo.url || '');
      });
    }
    var checkBtn = $('#checkUpdateBtn');
    if (checkBtn) checkBtn.addEventListener('click', function () { checkUpdate(true); });
    renderUpdate();

    renderAll();
    checkOnline();
    showTab('library');
    setInterval(checkOnline, 4000);
    setTimeout(function () {
      if (hasNative() && Native.checkUpdate && navigator.onLine !== false) checkUpdate(false);
    }, 2500);
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init);
  } else {
    init();
  }
})();
