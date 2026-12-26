import { mkdirSync } from 'node:fs';
import { randomBytes } from 'node:crypto';
import { expect, test, type Browser, type BrowserContext, type Page } from '@playwright/test';

/** An iPhone's screen; the engine is Chromium, so this is not a test of Safari. */
const PHONE = { viewport: { width: 390, height: 844 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true };
const SHOTS = process.env.ZUMROS_SHOTS;
if (SHOTS) mkdirSync(SHOTS, { recursive: true });

const password = () => `${randomBytes(9).toString('base64url')}-Test`;
/** A made-up address on a reserved name; what matters is that nobody but its owner ever gets it. */
const SECRET_HOST = 'zumra-kaynak.example.com';
const SECRET_USER = 'uye-4821';
const SECRET_PASSWORD = 'cok-gizli-7193';

test.describe.configure({ mode: 'serial' });

let contexts: BrowserContext[] = [];
test.afterAll(async () => {
  await Promise.all(contexts.map((c) => c.close()));
  contexts = [];
});

async function phone(browser: Browser, baseURL: string): Promise<{ page: Page; seen: string[]; errors: string[] }> {
  const context = await browser.newContext({ ...PHONE, baseURL, permissions: [] });
  contexts.push(context);
  const page = await context.newPage();
  // Everything the server tells this browser, over HTTP and over the room's socket.
  const seen: string[] = [];
  const errors: string[] = [];
  page.on('response', async (response) => {
    if (response.url().includes('/api/')) seen.push(await response.text().catch(() => ''));
  });
  page.on('websocket', (ws) => ws.on('framereceived', (frame) => seen.push(String(frame.payload))));
  page.on('pageerror', (error) => errors.push(error.message));
  page.on('console', (message) => {
    if (message.type() === 'error' && /Content Security Policy|React|Uncaught/.test(message.text())) errors.push(message.text());
  });
  return { page, seen, errors };
}

const shot = async (page: Page, name: string) => {
  if (SHOTS) await page.screenshot({ path: `${SHOTS}/${name}.png`, animations: 'disabled' });
};

test('two accounts become friends, share a room and talk, and no source leaves its owner', async ({ browser, baseURL, request }) => {
  const token = process.env.ZUMROS_IT_BOOTSTRAP_TOKEN;
  expect(baseURL && token, 'start tools/integration/local-server.sh first').toBeTruthy();
  const yigit = await phone(browser, baseURL as string);
  const zumra = await phone(browser, baseURL as string);
  const passwords = { yigit: password(), zumra: password() };

  await test.step('the administrator sets the server up and invites the second account', async () => {
    const { page } = yigit;
    await page.goto('/setup');
    await page.getByLabel('Kurulum anahtarı', { exact: true }).fill(token as string);
    await page.getByLabel('Kullanıcı adı').fill('yigit');
    await page.getByLabel('Görünen ad').fill('Yiğit');
    await page.getByLabel('Parola', { exact: true }).fill(passwords.yigit);
    await page.getByLabel('Parola (tekrar)').fill(passwords.yigit);
    await page.getByRole('button', { name: 'Yönetici hesabını oluştur' }).click();
    await expect(page.getByRole('heading', { level: 1, name: 'Genel bakış' })).toBeVisible();
    await page.goto('/users');
    await page.getByRole('button', { name: 'Kullanıcı oluştur' }).first().click();
    const dialog = page.getByRole('dialog');
    await dialog.getByLabel('Kullanıcı adı').fill('zumra');
    await dialog.getByLabel('Görünen ad').fill('Zümra');
    await dialog.getByRole('button', { name: 'Kullanıcı oluştur' }).click();
    const link = await page.getByLabel('Davet bağlantısı').inputValue();

    await zumra.page.goto(new URL(link).pathname + new URL(link).search);
    await zumra.page.getByLabel('Yeni parola', { exact: true }).fill(passwords.zumra);
    await zumra.page.getByLabel('Yeni parola (tekrar)').fill(passwords.zumra);
    await zumra.page.getByRole('button', { name: 'Parolayı belirle' }).click();
    await zumra.page.getByRole('link', { name: 'Watch Party’ye gir' }).click();
  });

  await test.step('an ordinary account signs in from its phone and lands in Watch Party', async () => {
    const { page } = zumra;
    await expect(page.getByRole('heading', { level: 1, name: 'Giriş yap' })).toBeVisible();
    await shot(page, '01-giris');
    await page.getByLabel('Kullanıcı adı').fill('zumra');
    await page.getByLabel('Parola', { exact: true }).fill(passwords.zumra);
    await page.getByRole('button', { name: 'Giriş yap' }).click();
    await expect(page.getByRole('heading', { name: 'Yanındaki koltuklar boş' })).toBeVisible();
    await shot(page, '02-bos');
    // The panel is not hers: its address leads back here.
    await page.goto('/users');
    await expect(page.getByRole('heading', { level: 1, name: 'Watch Party' })).toBeVisible();
  });

  await test.step('she adds a source of her own', async () => {
    const { page } = zumra;
    await page.getByRole('link', { name: 'Hesabım' }).click();
    await expect(page.getByText('Kullanıcı adı: zumra')).toBeVisible();
    await shot(page, '03-hesabim');
    await page.getByRole('link', { name: /Kaynaklarım/ }).click();
    await page.getByRole('link', { name: 'Kaynak ekle' }).first().click();
    await page.getByText('Xtream Codes', { exact: true }).click();
    await page.getByLabel('Ad', { exact: true }).fill('Benim listem');
    await page.getByRole('textbox', { name: 'Sunucu adresi' }).fill(`http://${SECRET_HOST}:8080`);
    await page.getByRole('textbox', { name: 'Kullanıcı adı' }).fill(SECRET_USER);
    await page.getByLabel('Parola', { exact: true }).fill(SECRET_PASSWORD);
    await page.getByRole('button', { name: 'Kaynak ekle' }).click();
    await expect(page.getByText('Benim listem').first()).toBeVisible();
    await shot(page, '04-kaynaklarim');
  });

  await test.step('they become friends with a code', async () => {
    await zumra.page.goto('/watch/friends');
    await zumra.page.getByRole('button', { name: 'Ekle' }).click();
    await zumra.page.getByRole('button', { name: 'Kod üret' }).click();
    const code = (await zumra.page.getByTestId('revealed-code').textContent()) as string;
    expect(code).toMatch(/^[A-Z0-9]{4}-[A-Z0-9]{4}$/);
    await shot(zumra.page, '05-kodum');
    await zumra.page.getByRole('dialog').getByRole('button', { name: 'Kapat' }).click();

    await yigit.page.goto('/watch/friends');
    await yigit.page.getByRole('button', { name: 'Ekle' }).click();
    await yigit.page.getByText('Kod gir', { exact: true }).click();
    await yigit.page.getByLabel('Arkadaşının kodu').fill(code.toLowerCase());
    await yigit.page.getByRole('button', { name: 'İstek gönder' }).click();
    await expect(yigit.page.getByText('İstek gitti: Zümra.')).toBeVisible();

    await zumra.page.reload();
    await expect(zumra.page.getByRole('heading', { name: 'Sana gelen istekler' })).toBeVisible();
    await shot(zumra.page, '06-istek');
    await zumra.page.getByRole('button', { name: 'Kabul et' }).click();
    await expect(zumra.page.getByText('Yiğit ile artık arkadaşsınız.')).toBeVisible();
  });

  await test.step('he opens a private room and invites her', async () => {
    const { page } = yigit;
    await page.goto('/watch/new');
    await page.getByText('Maç akşamı').click();
    await page.getByText('Odadaki herkes').click();
    await page.getByRole('checkbox', { name: 'Zümra' }).check({ force: true });
    await shot(page, '07-oda-kur');
    await page.getByRole('button', { name: 'Odayı kur' }).click();
    await expect(page.getByRole('heading', { level: 1, name: 'Maç akşamı' })).toBeVisible();
    await expect(page.getByText('1 kişi · Sohbet açık')).toBeVisible();

    await zumra.page.goto('/watch');
    await expect(zumra.page.getByRole('heading', { name: 'Davetler' })).toBeVisible();
    await shot(zumra.page, '08-davet');
    await zumra.page.getByRole('button', { name: /Yiğit/ }).click();
    await expect(zumra.page.getByRole('dialog', { name: 'Yiğit seni odasına davet etti' })).toBeVisible();
    await shot(zumra.page, '09-davet-sayfasi');
    await zumra.page.getByRole('button', { name: 'Odaya katıl' }).click();
    await expect(zumra.page.getByText('2 kişi · Sohbet açık')).toBeVisible();
    await expect(page.getByText('2 kişi · Sohbet açık')).toBeVisible();
  });

  const write = async (page: Page, text: string) => {
    await page.getByRole('textbox', { name: 'Mesaj yaz' }).fill(text);
    await page.getByRole('button', { name: 'Gönder', exact: true }).click();
  };
  const log = (page: Page) => page.getByRole('log');

  await test.step('they talk and react', async () => {
    await write(yigit.page, 'Hoş geldin, başlıyoruz.');
    await expect(log(zumra.page).getByText('Hoş geldin, başlıyoruz.')).toBeVisible();
    await write(zumra.page, 'Geldim! Neler kaçırdım?');
    await expect(log(yigit.page).getByText('Geldim! Neler kaçırdım?')).toBeVisible();
    await write(yigit.page, 'Daha yeni başladı 🙂');
    await expect(log(zumra.page).getByText('Daha yeni başladı 🙂')).toBeVisible();
    await zumra.page.getByRole('log').click();
    await zumra.page.getByRole('button', { name: '🔥 tepkisi gönder' }).click();
    await yigit.page.getByRole('log').click();
    await expect(yigit.page.locator('.risen__one', { hasText: 'Zümra' })).toBeVisible();
    await shot(yigit.page, '10-sohbet');
  });

  await test.step('an Android device picks the channel and every page follows', async () => {
    const android = await androidSession(request, 'yigit', passwords.yigit);
    const room = await request.get('/api/v1/rooms', { headers: { Authorization: `Bearer ${android}` } });
    const id = ((await room.json()) as { room: { id: string } }).room.id;
    await chooseChannel(baseURL as string, id, android, { name: 'Örnek Spor', tvgId: 'ornek.spor' });
    await expect(zumra.page.getByText('Örnek Spor')).toBeVisible();
    await expect(zumra.page.getByText('Yiğit seçti')).toBeVisible();
    await expect(yigit.page.getByText('Sen seçtin')).toBeVisible();
    await shot(zumra.page, '11-oda');
  });

  await test.step('an address is not passed on', async () => {
    await write(zumra.page, 'http://example.com/yayin.m3u8');
    await expect(zumra.page.getByText('Sohbette bağlantı, adres ya da parola paylaşılamaz.')).toBeVisible();
    await shot(zumra.page, '12-baglanti-yok');
    // Changed instead of thrown away, with the keyboard still open; then deleted.
    await log(zumra.page).getByRole('button', { name: 'Düzenle' }).click();
    await expect(zumra.page.getByRole('textbox', { name: 'Mesaj yaz' })).toHaveValue('http://example.com/yayin.m3u8');
    await expect(log(zumra.page).getByText('example.com')).toHaveCount(0);
    await zumra.page.getByRole('button', { name: 'Gönder', exact: true }).click();
    await log(zumra.page).getByRole('button', { name: 'Sil' }).click();
    await expect(log(zumra.page).getByText('example.com')).toHaveCount(0);
    await expect(log(yigit.page).getByText('example.com')).toHaveCount(0);
  });

  await test.step('a lost connection comes back and sends what was written once', async () => {
    const context = zumra.page.context();
    await context.setOffline(true);
    await expect(zumra.page.getByText('Bağlantı koptu. Yeniden bağlanıyor…')).toBeVisible();
    await write(zumra.page, 'Tünelden çıkıyorum');
    await shot(zumra.page, '13-koptu');
    await log(zumra.page).click({ position: { x: 5, y: 5 } }); // Closes the keyboard: the header is whole again.
    await context.setOffline(false);
    await expect(zumra.page.getByText('2 kişi · Sohbet açık')).toBeVisible({ timeout: 30_000 });
    await expect(log(yigit.page).getByText('Tünelden çıkıyorum')).toHaveCount(1);
    await expect(log(zumra.page).getByText('Tünelden çıkıyorum')).toHaveCount(1);
  });

  await test.step('the seats and the room settings', async () => {
    await yigit.page.getByRole('button', { name: 'Katılımcılar' }).first().click();
    await expect(yigit.page.getByRole('dialog', { name: 'Katılımcılar' })).toBeVisible();
    await shot(yigit.page, '14-katilimcilar');
    await yigit.page.getByRole('dialog').getByRole('button', { name: 'Kapat' }).click();
    await yigit.page.getByRole('button', { name: 'Oda ayarları' }).click();
    await shot(yigit.page, '15-oda-ayarlari');
    await yigit.page.getByLabel('Odanın adı').fill('Derbi gecesi');
    await yigit.page.getByRole('button', { name: 'Adı kaydet' }).click();
    await expect(zumra.page.getByRole('heading', { level: 1, name: 'Derbi gecesi' })).toBeVisible();
  });

  await test.step('closing the room ends it for everyone', async () => {
    await yigit.page.getByRole('button', { name: /^Odayı kapat/ }).click();
    await yigit.page.getByRole('alertdialog').getByRole('button', { name: 'Odayı kapat' }).click();
    await expect(yigit.page.getByRole('heading', { level: 1, name: 'Watch Party' })).toBeVisible();
    await expect(zumra.page.getByRole('heading', { name: 'Oda kapatıldı' })).toBeVisible();
    await shot(zumra.page, '16-kapandi');
  });

  await test.step('her source never reached him, the administrator, and her password never left the server', async () => {
    await yigit.page.goto('/sources');
    await expect(yigit.page.getByRole('heading', { level: 1, name: 'Kaynaklarım' })).toBeVisible();
    await expect(yigit.page.getByText('Benim listem')).toHaveCount(0);
    await yigit.page.goto('/');
    await yigit.page.goto('/audit');
    await expect(yigit.page.getByRole('heading', { level: 1, name: 'İşlem geçmişi' })).toBeVisible();
    for (const secret of [SECRET_HOST, SECRET_USER, SECRET_PASSWORD, 'Benim listem']) {
      expect(yigit.seen.filter((text) => text.includes(secret)), `the administrator was sent "${secret}"`).toEqual([]);
    }
    expect(zumra.seen.filter((text) => text.includes(SECRET_PASSWORD) || text.includes(SECRET_USER))).toEqual([]);
  });

  expect(yigit.errors).toEqual([]);
  expect(zumra.errors).toEqual([]);
});

/** Signs an Android phone in, as the app does. */
async function androidSession(request: import('@playwright/test').APIRequestContext, username: string, secret: string): Promise<string> {
  const { kdf } = (await (await request.post('/api/v1/auth/prelogin', { data: { username } })).json()) as {
    kdf: { salt: string; iterations: number };
  };
  const { pbkdf2Sync } = await import('node:crypto');
  const authKey = pbkdf2Sync(Buffer.from(secret, 'utf8'), Buffer.from(kdf.salt, 'base64'), kdf.iterations, 32, 'sha256').toString('base64');
  const answer = await request.post('/api/v1/auth/login', {
    data: { client: 'android', username, authKey, device: { name: 'Android telefon', platform: 'android-phone', appVersion: '0.0.0' } },
  });
  expect(answer.status(), await answer.text()).toBe(200);
  const body = (await answer.json()) as { token: string };
  return body.token;
}

async function chooseChannel(baseURL: string, roomId: string, token: string, channel: { name: string; tvgId?: string }): Promise<void> {
  const url = `${baseURL.replace(/^http/, 'ws')}/api/v1/rooms/${roomId}/live`;
  // Node's own WebSocket takes headers, as OkHttp does in the app; a browser's cannot.
  const socket = new WebSocket(url, { headers: { Authorization: `Bearer ${token}` } } as unknown as string[]);
  await new Promise<void>((resolve, reject) => {
    socket.onerror = () => reject(new Error('the Android device was not let into the room'));
    socket.onmessage = (event) => {
      const message = JSON.parse(String(event.data)) as { type: string };
      if (message.type === 'hello') socket.send(JSON.stringify({ type: 'channel', ...channel }));
      if (message.type === 'channel') resolve();
      if (message.type === 'error') reject(new Error(String(event.data)));
    };
  });
  socket.close();
}
