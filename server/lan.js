import ipaddr from 'ipaddr.js';
import qrcode from 'qrcode-generator';

function privateV4(value) {
  if (!ipaddr.IPv4.isValidFourPartDecimal(value)) return null;
  const address = ipaddr.IPv4.parse(value);
  return address.range() === 'private' ? address : null;
}

export function lanBinding(host, cidr) {
  if (!host && !cidr) return null;
  const address = privateV4(host ?? '');
  const [, network, prefix] = /^(\d{1,3}(?:\.\d{1,3}){3})\/(2[4-9]|3[0-2])$/.exec(cidr ?? '') ?? [];
  const subnet = privateV4(network ?? '');
  if (!address || !subnet || !address.match(subnet, Number(prefix))) {
    throw new Error('PUBLIC_LAN_HOST özel IPv4 olmalı ve PUBLIC_LAN_CIDR /24–/32 ağında bulunmalı.');
  }
  return {
    host: address.toString(),
    allows(remoteAddress) {
      if (!remoteAddress || !ipaddr.isValid(remoteAddress)) return false;
      const peer = ipaddr.process(remoteAddress);
      return peer.kind() === 'ipv4' && peer.range() === 'private' && peer.match(subnet, Number(prefix));
    }
  };
}

export function lanSetupPage(baseUrl, prefix) {
  const head = '<!doctype html><html lang="tr"><meta charset="utf-8">' +
    '<meta name="viewport" content="width=device-width,initial-scale=1">' +
    '<title>NuvioTRlns kişisel eklenti</title><main><h1>Kişisel eklenti kurulumu</h1>';
  const tail = '<p><a href="/">Yönetim paneline dön</a></p></main></html>';
  if (!baseUrl || !prefix) return head + '<p>Yerel ağ eklentisi etkin değil veya dinleyici başlatılamadı.</p>' + tail;
  const url = baseUrl + prefix + '/addon/manifest.json';
  const qr = qrcode(0, 'M');
  qr.addData(url);
  qr.make();
  return head +
    '<p>Telefonunuz aynı güvenilir Wi-Fi ağındayken QR kodunu okutun. Bağlantıyı Nuvio’nun Addons bölümüne yapıştırın.</p>' +
    '<p><img src="' + qr.createDataURL(5, 20) + '" alt="Kişisel eklenti bağlantısının QR kodu"></p>' +
    '<p><label for="install-url">Kişisel eklenti bağlantısı</label></p>' +
    '<p><textarea id="install-url" readonly rows="3" cols="38" spellcheck="false">' + url + '</textarea></p>' +
    '<p>Bağlantıyı başkalarıyla paylaşmayın. Bu yerel bağlantı HTTP kullanır.</p>' + tail;
}
