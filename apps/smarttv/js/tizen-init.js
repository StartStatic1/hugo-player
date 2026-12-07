/* Samsung Tizen: carrega a Samsung Product API (webapis: rede etc.); fora do Tizen não faz nada (LG/PC). */
try { if (window.tizen) document.write('<script src="$WEBAPIS/webapis/webapis.js"><\/script>'); } catch (e) {}
