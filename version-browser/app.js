(() => {
  const PRE_RELEASE = ["alpha", "beta", "-rc", ".rc", "snapshot", "milestone", "preview"];

  const form = document.getElementById("lookup-form");
  const coordInput = document.getElementById("coord");
  const suggestList = document.getElementById("suggest-list");
  const includePre = document.getElementById("include-prerelease");
  const lookupBtn = document.getElementById("lookup-btn");
  const statusEl = document.getElementById("status");
  const sourcesEl = document.getElementById("sources");
  const resultsEl = document.getElementById("results");
  const rowsEl = document.getElementById("version-rows");

  let lastPayload = null;
  let sortKey = "version";
  let sortDir = "desc"; // asc | desc
  let suggestItems = [];
  let suggestIndex = -1;
  let suggestTimer = null;
  let suggestSeq = 0;

  form.addEventListener("submit", async (e) => {
    e.preventDefault();
    hideSuggest();
    await lookup();
  });

  includePre.addEventListener("change", () => {
    if (lastPayload) render(lastPayload);
  });

  coordInput.addEventListener("input", () => {
    const q = coordInput.value.trim();
    clearTimeout(suggestTimer);
    if (!shouldSuggest(q)) {
      hideSuggest();
      return;
    }
    suggestTimer = setTimeout(() => fetchSuggest(q), 280);
  });

  coordInput.addEventListener("keydown", (e) => {
    if (suggestList.classList.contains("hidden") || !suggestItems.length) return;
    if (e.key === "ArrowDown") {
      e.preventDefault();
      suggestIndex = Math.min(suggestIndex + 1, suggestItems.length - 1);
      paintSuggestActive();
    } else if (e.key === "ArrowUp") {
      e.preventDefault();
      suggestIndex = Math.max(suggestIndex - 1, 0);
      paintSuggestActive();
    } else if (e.key === "Enter" && suggestIndex >= 0) {
      e.preventDefault();
      chooseSuggest(suggestItems[suggestIndex]);
    } else if (e.key === "Escape") {
      hideSuggest();
    }
  });

  document.addEventListener("click", (e) => {
    if (!e.target.closest(".suggest-wrap")) hideSuggest();
  });

  document.querySelectorAll("th.sortable").forEach((th) => {
    th.addEventListener("click", () => {
      const key = th.dataset.sort;
      if (!key) return;
      if (sortKey === key) {
        sortDir = sortDir === "asc" ? "desc" : "asc";
      } else {
        sortKey = key;
        sortDir = key === "version" || key === "date" || key === "major" ? "desc" : "asc";
      }
      updateSortHeaders();
      if (lastPayload) render(lastPayload);
    });
  });

  updateSortHeaders();

  function shouldSuggest(q) {
    if (!q || q.length < 2) return false;
    const parsed = parseCoord(q);
    // Complete g:a with both sides filled → no suggest needed
    if (parsed) return false;
    return true;
  }

  async function fetchSuggest(q) {
    const seq = ++suggestSeq;
    try {
      const res = await fetch(`/api/suggest?q=${encodeURIComponent(q)}`);
      const body = await res.json().catch(() => ({}));
      if (seq !== suggestSeq) return;
      if (!res.ok) throw new Error(body.error || `HTTP ${res.status}`);
      suggestItems = body.candidates || [];
      suggestIndex = suggestItems.length ? 0 : -1;
      renderSuggest();
    } catch (err) {
      if (seq !== suggestSeq) return;
      hideSuggest();
    }
  }

  function renderSuggest() {
    if (!suggestItems.length) {
      hideSuggest();
      return;
    }
    suggestList.innerHTML = suggestItems.map((item, i) => `
      <li role="option" id="suggest-opt-${i}">
        <button type="button" data-index="${i}" class="${i === suggestIndex ? "active" : ""}">
          <span>${escapeHtml(item.groupId)}:${escapeHtml(item.artifactId)}</span>
          <span class="meta">latest ${escapeHtml(item.latestVersion || "—")} · versions ${item.versionCount ?? "—"}</span>
        </button>
      </li>
    `).join("");
    suggestList.querySelectorAll("button").forEach((btn) => {
      btn.addEventListener("mousedown", (e) => {
        e.preventDefault();
        chooseSuggest(suggestItems[Number(btn.dataset.index)]);
      });
    });
    suggestList.classList.remove("hidden");
    coordInput.setAttribute("aria-expanded", "true");
    paintSuggestActive();
  }

  function paintSuggestActive() {
    suggestList.querySelectorAll("button").forEach((btn, i) => {
      btn.classList.toggle("active", i === suggestIndex);
    });
  }

  function chooseSuggest(item) {
    if (!item) return;
    coordInput.value = `${item.groupId}:${item.artifactId}`;
    hideSuggest();
    lookup();
  }

  function hideSuggest() {
    suggestItems = [];
    suggestIndex = -1;
    suggestList.innerHTML = "";
    suggestList.classList.add("hidden");
    coordInput.setAttribute("aria-expanded", "false");
  }

  async function lookup() {
    const parsed = parseCoord(coordInput.value);
    if (!parsed) {
      setStatus("候補から選ぶか、groupId:artifactId 形式で入力してください", true);
      const q = coordInput.value.trim();
      if (shouldSuggest(q)) fetchSuggest(q);
      return;
    }

    lookupBtn.disabled = true;
    setStatus(`${parsed.groupId}:${parsed.artifactId} を取得中…`);
    resultsEl.classList.add("hidden");
    sourcesEl.classList.add("hidden");
    sourcesEl.innerHTML = "";

    try {
      const url = `/api/versions?g=${encodeURIComponent(parsed.groupId)}&a=${encodeURIComponent(parsed.artifactId)}`;
      const res = await fetch(url);
      const body = await res.json().catch(() => ({}));
      if (!res.ok) {
        throw new Error(body.error || `HTTP ${res.status}`);
      }
      lastPayload = body;
      render(body);
      setStatus(`${body.groupId}:${body.artifactId}`);
    } catch (err) {
      lastPayload = null;
      setStatus(err.message || String(err), true);
      if (/Failed to fetch|NetworkError/i.test(String(err))) {
        setStatus("プロキシに接続できません。先に ProxyServer を起動してください（README 参照）。", true);
      }
    } finally {
      lookupBtn.disabled = false;
    }
  }

  function render(payload) {
    const includePrerelease = includePre.checked;
    const dates = payload.dates || {};
    const sources = payload.sources || {};
    const versions = (payload.versions || []).map((v) => ({
      version: v,
      pre: isPreRelease(v),
      major: getMajor(v),
      date: dates[v] || "",
      kind: isPreRelease(v) ? "pre-release" : "stable",
    }));

    const visible = includePrerelease ? versions : versions.filter((v) => !v.pre);
    const majorLatest = selectLatest(
      visible.map((v) => v.version),
      getMajor(payload.hintMajorVersion || visible[0]?.version)
    );
    const allLatest = selectLatest(visible.map((v) => v.version), null);

    renderSources(sources);

    const sorted = [...visible].sort((a, b) => {
      const cmp = compareRows(a, b, sortKey);
      return sortDir === "asc" ? cmp : -cmp;
    });

    rowsEl.innerHTML = "";
    for (const row of sorted) {
      const tr = document.createElement("tr");
      if (row.version === majorLatest) tr.classList.add("flag-major");
      if (row.version === allLatest) tr.classList.add("flag-all");

      const published = row.date || "—";
      const centralVer = `https://central.sonatype.com/artifact/${payload.groupId}/${payload.artifactId}/${encodeURIComponent(row.version)}`;
      const repoVer = `${sources.repo || ""}${encodeURIComponent(row.version)}/`;

      tr.innerHTML = `
        <td class="mono">${escapeHtml(row.version)}</td>
        <td class="mono">${escapeHtml(published)}</td>
        <td>${escapeHtml(row.kind)}</td>
        <td class="mono">${row.major ?? "—"}</td>
        <td class="source-links">
          <a href="${escapeHtml(centralVer)}" target="_blank" rel="noopener noreferrer">Central</a>
          <a href="${escapeHtml(repoVer)}" target="_blank" rel="noopener noreferrer">repo1</a>
        </td>
      `;
      rowsEl.appendChild(tr);
    }

    resultsEl.classList.remove("hidden");
  }

  function compareRows(a, b, key) {
    switch (key) {
      case "version":
        return compareVersion(a.version, b.version);
      case "date": {
        const da = a.date || "";
        const db = b.date || "";
        if (!da && !db) return compareVersion(a.version, b.version);
        if (!da) return -1;
        if (!db) return 1;
        return da < db ? -1 : da > db ? 1 : compareVersion(a.version, b.version);
      }
      case "kind": {
        const cmp = a.kind.localeCompare(b.kind);
        return cmp !== 0 ? cmp : compareVersion(a.version, b.version);
      }
      case "major": {
        const ma = a.major ?? -1;
        const mb = b.major ?? -1;
        if (ma !== mb) return ma - mb;
        return compareVersion(a.version, b.version);
      }
      default:
        return 0;
    }
  }

  function updateSortHeaders() {
    document.querySelectorAll("th.sortable").forEach((th) => {
      const key = th.dataset.sort;
      if (key === sortKey) {
        th.setAttribute("aria-sort", sortDir === "asc" ? "ascending" : "descending");
        th.dataset.dir = sortDir;
      } else {
        th.setAttribute("aria-sort", "none");
        delete th.dataset.dir;
      }
    });
  }

  function renderSources(sources) {
    const rows = [
      ["metadata", sources.metadata],
      ["dates", sources.dates],
      ["repo", sources.repo],
      ["central", sources.central],
    ].filter(([, url]) => !!url);

    if (!rows.length) {
      sourcesEl.classList.add("hidden");
      sourcesEl.innerHTML = "";
      return;
    }

    sourcesEl.innerHTML = rows.map(([label, url]) => `
      <div class="src-row">
        <span class="src-label">${escapeHtml(label)}</span>
        <a href="${escapeHtml(url)}" target="_blank" rel="noopener noreferrer">${escapeHtml(url)}</a>
      </div>
    `).join("");
    sourcesEl.classList.remove("hidden");
  }

  function parseCoord(raw) {
    const text = (raw || "").trim();
    if (!text) return null;
    const parts = text.split(":");
    if (parts.length !== 2) return null;
    const groupId = parts[0].trim();
    const artifactId = parts[1].trim();
    if (!groupId || !artifactId) return null;
    return { groupId, artifactId };
  }

  function isPreRelease(version) {
    const v = String(version).toLowerCase();
    return PRE_RELEASE.some((p) => v.includes(p));
  }

  function getMajor(version) {
    if (!version) return null;
    const m = String(version).match(/\d+/);
    return m ? Number(m[0]) : null;
  }

  function selectLatest(versions, majorFilter) {
    let best = null;
    for (const v of versions) {
      if (majorFilter != null && getMajor(v) !== majorFilter) continue;
      if (best == null || compareVersion(v, best) > 0) best = v;
    }
    return best;
  }

  function compareVersion(a, b) {
    const pa = splitVersion(a);
    const pb = splitVersion(b);
    const n = Math.max(pa.length, pb.length);
    for (let i = 0; i < n; i++) {
      const ca = pa[i] ?? { num: 0, qual: "" };
      const cb = pb[i] ?? { num: 0, qual: "" };
      if (ca.num !== cb.num) return ca.num - cb.num;
      if (ca.qual !== cb.qual) return ca.qual < cb.qual ? -1 : ca.qual > cb.qual ? 1 : 0;
    }
    return 0;
  }

  function splitVersion(v) {
    return String(v)
      .split(/[.\-_]/)
      .filter(Boolean)
      .map((part) => {
        const m = part.match(/^(\d+)?(.*)$/);
        return { num: m && m[1] ? Number(m[1]) : 0, qual: (m && m[2] ? m[2] : "").toLowerCase() };
      });
  }

  function setStatus(msg, isError = false) {
    statusEl.textContent = msg || "";
    statusEl.classList.toggle("error", !!isError);
  }

  function escapeHtml(s) {
    return String(s)
      .replaceAll("&", "&amp;")
      .replaceAll("<", "&lt;")
      .replaceAll(">", "&gt;")
      .replaceAll('"', "&quot;");
  }

  if (!coordInput.value) {
    coordInput.value = "jaxen:jaxen";
  }
})();
