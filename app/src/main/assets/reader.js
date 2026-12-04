"use strict";
for (const node of document.querySelectorAll(".math")) {
    const original = node.textContent;
    try {
        katex.render(node.dataset.tex, node, {
            displayMode: node.classList.contains("display"),
            throwOnError: true,
            trust: false
        });
    } catch {
        node.textContent = original;
    }
}
const markers = Array.from(document.querySelectorAll("[data-line]"));
let visible;
function visibleMarkers() {
    if (!visible) visible = markers.filter(el => el.getClientRects().length > 0);
    return visible;
}
document.addEventListener("toggle", () => { visible = null; }, true);

function readerGo(line, offset = 0) {
    let lo = 0, hi = markers.length;
    while (lo < hi) {
        const mid = (lo + hi) >>> 1;
        if (+markers[mid].dataset.line <= line) lo = mid + 1;
        else hi = mid;
    }
    const el = markers[Math.max(0, lo - 1)];
    if (!el) return;
    for (let parent = el.parentElement; parent; parent = parent.parentElement) {
        if (parent.tagName === "DETAILS" && el !== parent.firstElementChild) parent.open = true;
    }
    visible = null;
    window.scrollBy(0, el.getBoundingClientRect().top + offset);
}
function readerPosition() {
    const items = visibleMarkers();
    let lo = 0, hi = items.length;
    while (lo < hi) {
        const mid = (lo + hi) >>> 1;
        if (items[mid].getBoundingClientRect().top <= 1) lo = mid + 1;
        else hi = mid;
    }
    const el = items[Math.max(0, lo - 1)];
    return el ? [+el.dataset.line, Math.max(0, Math.round(-el.getBoundingClientRect().top))] : [1, 0];
}
