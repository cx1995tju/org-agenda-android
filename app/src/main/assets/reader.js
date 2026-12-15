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

async function renderDiagrams(figures) {
    const renderer = window.mermaid;
    if (renderer) renderer.initialize({
        startOnLoad: false,
        securityLevel: "strict",
        suppressErrorRendering: true,
        theme: matchMedia("(prefers-color-scheme: dark)").matches ? "dark" : "default"
    });
    const stage = document.createElement("div");
    stage.className = "diagram-stage";
    stage.setAttribute("aria-hidden", "true");
    document.body.append(stage);
    try {
        for (const [index, figure] of figures.entries()) {
            const details = figure.querySelector("details");
            const source = details.querySelector("code").textContent;
            let svg;
            try {
                const result = await renderer.render("orgDiagram" + index, source, stage);
                const template = document.createElement("template");
                template.innerHTML = result.svg;
                svg = template.content.querySelector("svg");
                if (!svg) throw new Error("Missing diagram");
            } catch {
                details.querySelector("summary").textContent = "Mermaid 图表未能渲染，查看源码";
                details.open = true;
                continue;
            } finally {
                stage.replaceChildren();
            }
            const restore = figure.getBoundingClientRect().bottom < 0 ? readerPosition() : null;
            figure.querySelector(".diagram-output").replaceChildren(svg);
            const width = svg.viewBox.baseVal.width;
            if (width > 0) {
                svg.style.width = width + "px";
                svg.style.maxWidth = "none";
            }
            if (restore) readerGo(...restore);
        }
    } finally {
        stage.remove();
    }
}

const figures = document.querySelectorAll(".org-diagram");
if (figures.length) renderDiagrams(figures);

function followBrowserPosition() {
    const match = /^#line=(\d+)&offset=(\d+)$/.exec(location.hash);
    if (match) readerGo(Number(match[1]), Number(match[2]));
}
window.addEventListener("hashchange", followBrowserPosition);
followBrowserPosition();
