/* Preenche o código Downloader em caixas e copia ao toque. */
(function () {
  "use strict";
  function code() {
    return (window.HUGO_SITE && window.HUGO_SITE.downloaderCode) || "";
  }
  function fill() {
    var c = code();
    document.querySelectorAll("[data-dl-digits]").forEach(function (el) {
      el.setAttribute("aria-label", c);
      el.innerHTML = c.split("").map(function (d) { return "<b>" + d + "</b>"; }).join("");
    });
    document.querySelectorAll("[data-copy-code]").forEach(function (el) {
      el.setAttribute("data-copy", c);
    });
  }
  document.addEventListener("click", function (e) {
    var b = e.target.closest("[data-copy]");
    if (!b) return;
    var t = b.getAttribute("data-copy") || "";
    if (!t) return;
    var old = b.textContent;
    function done() {
      b.textContent = window.T ? T("Copiado ✓") : "Copiado ✓";
      setTimeout(function () { b.textContent = old; }, 1600);
    }
    function fallback() {
      var i = document.createElement("input");
      i.value = t;
      document.body.appendChild(i);
      i.select();
      try { document.execCommand("copy"); } catch (err) {}
      i.remove();
      done();
    }
    if (navigator.clipboard) navigator.clipboard.writeText(t).then(done, fallback);
    else fallback();
  });
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", fill);
  else fill();
})();
