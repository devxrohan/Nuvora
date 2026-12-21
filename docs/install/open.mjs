const kinds = new Map([
  ["catalog", "Catalog"],
  ["cloudstream", "CloudStream repository"],
  ["nuvio", "Nuvio repository"],
  ["stremio", "Stremio add-on"],
]);

const params = new URLSearchParams(window.location.search);
const kind = params.get("kind") ?? "";
const address = params.get("url") ?? "";
const status = document.getElementById("source");
const link = document.getElementById("open");

let source;
try {
  source = new URL(address);
} catch {
  // The message below also covers a missing or invalid URL.
}

if (kinds.has(kind) && source?.protocol === "https:" && source.port === "" &&
    !source.username && !source.password && !source.hash && address.length <= 8192) {
  const fallback = encodeURIComponent(new URL("../", window.location.href).href);
  const destination = `install/${kind}?url=${encodeURIComponent(source.href)}`;
  link.href = /Chrom(?:e|ium)\//i.test(navigator.userAgent)
    ? `intent://${destination}#Intent;scheme=nuvora;package=com.devxrohan.nuvora;S.browser_fallback_url=${fallback};end`
    : `nuvora://${destination}`;
  link.hidden = false;
  status.textContent = `${kinds.get(kind)} from ${source.hostname}`;
} else {
  status.textContent = "This install link is missing a valid source.";
}
