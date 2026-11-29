import { abiNames, classifyDevice, minimumAndroid, recommendedPackage, releasePackages } from './device.mjs?v=2';

const releaseApi = 'https://api.github.com/repos/devxrohan/Nuvora/releases/latest';
const callToAction = document.querySelector('#download');
const picker = document.querySelector('#apk-architecture');
const preferenceKey = 'nuvora.downloadArchitecture';

async function identifyDevice() {
  const data = navigator.userAgentData;
  let hints = { platform: data?.platform };
  if (data?.getHighEntropyValues) {
    let timeout;
    try {
      const detailed = await Promise.race([
        data.getHighEntropyValues(['architecture', 'bitness', 'model', 'platformVersion']),
        new Promise(resolve => { timeout = setTimeout(resolve, 2000); }),
      ]);
      hints = { ...hints, ...detailed };
    } catch {
      // Manual APK choices still work in browsers that withhold these hints.
    } finally {
      clearTimeout(timeout);
    }
  }
  return classifyDevice(navigator.userAgent, hints);
}

async function latestRelease() {
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 6500);
  try {
    const response = await fetch(releaseApi, { signal: controller.signal });
    if (response.status === 404) return { message: 'The first stable release is pending.' };
    if (!response.ok) throw new Error('Release feed unavailable');
    const release = await response.json();
    const packages = releasePackages(release);
    return { release, packages, message: packages.size ? release.tag_name : 'No signed APKs are listed yet.' };
  } catch {
    return { message: 'Release information is unavailable. Check GitHub for updates.' };
  } finally {
    clearTimeout(timeout);
  }
}

function showDevice(device) {
  const output = document.querySelector('#device');
  if (!device.android) {
    output.textContent = 'Choose the architecture of the Android device you’re downloading for.';
    return;
  }
  const platform = device.tv ? 'Android TV / Fire TV' : 'Android';
  const version = device.version ? ' ' + device.version : '';
  if (device.unsupported) {
    output.textContent = platform + version + ' · Requires Android ' + minimumAndroid + '.0 or newer.';
  } else {
    output.textContent = platform + version + ' · ' + (device.abi ? abiNames[device.abi] + ' detected' : 'Choose your architecture below');
  }
}

const devicePromise = identifyDevice().then(device => { showDevice(device); return device; });
const [device, listing] = await Promise.all([devicePromise, latestRelease()]);
document.querySelector('#release').textContent = listing.message;
const packages = listing.packages ?? new Map();
const size = new Intl.NumberFormat('en', { maximumFractionDigits: 1 });
const rows = [...document.querySelectorAll('[data-abi]')];
for (const row of rows) {
  const abi = row.dataset.abi;
  const asset = packages.get(abi);
  const placeholder = row.querySelector('[data-action]');
  if (!asset) {
    placeholder.textContent = packages.size ? 'Unavailable in this release' : 'Awaiting release';
    continue;
  }
  const link = document.createElement('a');
  link.className = 'button';
  link.href = asset.browser_download_url;
  link.textContent = 'Download · ' + size.format(asset.size / 1048576) + ' MiB';
  link.setAttribute('aria-label', 'Download ' + abiNames[abi] + ' APK');
  placeholder.replaceWith(link);
}

function applySelection() {
  const recommendation = recommendedPackage(device, packages, picker.value);
  for (const row of rows) row.classList.toggle('recommended', row.dataset.abi === recommendation);
  callToAction.href = packages.get(recommendation)?.browser_download_url ?? '#packages';
  callToAction.textContent = recommendation ? 'Download ' + abiNames[recommendation] : 'Choose an APK';
}

if (!device.abi) {
  try {
    const savedAbi = localStorage.getItem(preferenceKey);
    if (packages.has(savedAbi)) picker.value = savedAbi;
  } catch {
    // The picker still works when local storage is unavailable.
  }
}
picker.addEventListener('change', () => {
  try {
    if (picker.value) localStorage.setItem(preferenceKey, picker.value);
    else localStorage.removeItem(preferenceKey);
  } catch {
    // The current choice still applies for this visit.
  }
  applySelection();
});
applySelection();
