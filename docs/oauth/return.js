(() => {
  const status = document.querySelector("#status");
  const query = new URLSearchParams(location.search);
  const fragment = new URLSearchParams(location.hash.slice(1));
  const pending = query.has("state") || fragment.has("state");
  const returned = query.has("code") || query.has("error") || fragment.has("access_token") || fragment.has("error");
  if (!pending || !returned) {
    status.textContent = "Start account sign-in from Nuvora to use this page.";
    return;
  }
  const callback = encodeURIComponent(location.href);
  for (const button of document.querySelectorAll("[data-package]")) {
    button.href = "intent://oauth?callback=" + callback + "#Intent;scheme=nuvora;package=" + button.dataset.package + ";end";
    button.hidden = false;
  }
  const copy = document.querySelector("#copy");
  if (navigator.clipboard) {
    copy.hidden = false;
    copy.addEventListener("click", async () => {
      try {
        await navigator.clipboard.writeText(location.href);
        status.textContent = "Redirect copied. Use Complete browser sign-in inside the same account in Nuvora.";
      } catch {
        status.textContent = "Copy the browser address and paste it into Nuvora.";
      }
    });
  }
})();
