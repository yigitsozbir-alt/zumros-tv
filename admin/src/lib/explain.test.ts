import { describe, expect, it } from 'vitest';
import { explainDeviceCode } from './explain';

describe('explainDeviceCode', () => {
  it('explains the codes of a channel its broadcaster signs, naming the service that failed', () => {
    expect(explainDeviceCode('sign.token.http.403')).toBe('Yayıncının imza servisi HTTP 403 ile cevap verdi.');
    expect(explainDeviceCode('sign.metadata.http.404')).toBe('Yayıncının bilgi servisi HTTP 404 ile cevap verdi.');
    expect(explainDeviceCode('sign.metadata.timeout')).toBe('Yayıncının bilgi servisi zamanında cevap vermedi.');
    expect(explainDeviceCode('sign.token.network')).toBe('Yayıncının imza servisine bağlanılamadı.');
    expect(explainDeviceCode('sign.token.not_successful')).toBe('Yayıncının imza servisi isteğin başarısız olduğunu bildirdi.');
    expect(explainDeviceCode('sign.metadata.region_blocked')).toBe('Yayıncı bu yayını cihazın bulunduğu bölgede sunmuyor.');
    expect(explainDeviceCode('sign.metadata.no_stream_address')).toBe(
      'Yayıncının bilgi servisi oynatılabilir bir HLS adresi vermedi.',
    );
    expect(explainDeviceCode('sign.stream.http.403')).toBe('Yayın, yeni alınan imzalı adresi HTTP 403 ile reddetti.');
    expect(explainDeviceCode('sign.stream.renewals')).toBe(
      'Yayın imzalı adresi kısa sürede defalarca reddetti; yenileme sınırına ulaşıldı.',
    );
  });

  it('leaves a code it does not know unexplained', () => {
    expect(explainDeviceCode('sign.metadata.something_new')).toBeNull();
    expect(explainDeviceCode('sign.elsewhere.http.403')).toBeNull();
    expect(explainDeviceCode('sign.token.http')).toBeNull();
  });

  it('explains the playback errors a signed channel can end in', () => {
    expect(explainDeviceCode('region_blocked')).toBe('Yayıncı bu yayını cihazın bulunduğu bölgede sunmuyor.');
    expect(explainDeviceCode('not_authorized')).toBe('Yayıncının servisi bu yayın için oynatma izni vermedi.');
    expect(explainDeviceCode('unexpected_response')).toBe('Yayıncının servisinden beklenmeyen bir cevap geldi.');
  });

  it('still explains the older codes', () => {
    expect(explainDeviceCode('http_403')).toBe('Sunucu HTTP 403 ile cevap verdi.');
    expect(explainDeviceCode('access_denied')).toBe('Yayın sunucusu bu cihazı reddetti (HTTP 401 ya da 403).');
    expect(explainDeviceCode(null)).toBeNull();
  });
});
