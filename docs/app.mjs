import { abiNames, classifyDevice, minimumAndroid, recommendedPackage, releasePackages } from './device.mjs';

const releaseApi = 'https://api.github.com/repos/devxrohan/Nuvora/releases/latest';
const callToAction = document.querySelector('#download');

async function identifyDevice() {
  const data = navigator.userAgentData;
  let hints = { platform: data?.platform };
  if (data?.getHighEntropyValues) {
    let timeout;
    try {
      const detailed = await Promise.race([
        data.getHighEntropyValues(['architecture', 'bitness', 'platformVersion']),
        new Promise(resolve => { timeout = setTimeout(resolve, 1000); }),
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
    output.textContent = 'Open this page on Android for a recommendation, or choose an APK below.';
    return;
  }
  const platform = device.tv ? 'Android TV / Fire TV' : 'Android';
  const version = device.version ? ' ' + device.version : '';
  if (device.unsupported) {
    output.textContent = platform + version + ' · Requires Android ' + minimumAndroid + '.0 or newer.';
  } else {
    output.textContent = platform + version + ' · ' + (device.abi ? abiNames[device.abi] + ' detected' : 'Universal APK recommended when architecture is hidden');
  }
}

const devicePromise = identifyDevice().then(device => { showDevice(device); return device; });
const [device, listing] = await Promise.all([devicePromise, latestRelease()]);
document.querySelector('#release').textContent = listing.message;
const packages = listing.packages ?? new Map();
const recommendation = recommendedPackage(device, packages);
const size = new Intl.NumberFormat('en', { maximumFractionDigits: 1 });
for (const row of document.querySelectorAll('[data-abi]')) {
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
  if (abi === recommendation) {
    row.classList.add('recommended');
    callToAction.href = link.href;
    callToAction.textContent = 'Download ' + abiNames[abi];
  }
}
