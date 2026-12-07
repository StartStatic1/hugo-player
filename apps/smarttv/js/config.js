var HUGO = {
  API: "https://api-hugo.streamflixvip.online",
  SITE: "https://hugo.streamflixvip.online",
  VERSION: (window.tizen ? "1.0.1" : "1.0.0"), /* 1.0.1 = build Samsung (Return Key Policy); LG segue em 1.0.0 */
  AVPLAY: false, /* Tizen: reprodução pelo <video> + hls.js (mesmo caminho testado no navegador); AVPlay desligado */
  STORE: true, /* build de loja (Samsung/LG). build.sh com STORE=0 gera o completo */
  DEMO: /[?&]demo=1/.test(location.search)
};
