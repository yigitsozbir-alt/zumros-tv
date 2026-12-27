# Gerçek cihaz test planı

Android TV (Mi Stick), iPhone ve gerçek IPTV yayını için. **Bu listedeki hiçbir madde henüz
yapılmadı**; bugüne kadarki bütün sonuçlar emülatör, Chromium ve yerel sunucudan geliyor
(`docs/testing.md`). Bir madde ancak yapıldıktan sonra "geçti" sayılır.

## Başlamadan önce

**Gerekenler:** Zümra'nın televizyonu ve kumandası, Yiğit'in iPhone'u, izin verilen gerçek bir IPTV
kaynağı, ikisi için aynı ev interneti. Süre ölçülecek yerlerde iPhone ile televizyonu videoya al;
süreyi sonradan videodan oku.

**Sıra:** 1. bölüm, yeni sunucu canlıya alındığı an yapılır; televizyonda hâlâ eski uygulama
(0.2.0) vardır. 3. bölüm, 0.3.0 yayımlandıktan sonra yapılır. İkisi de Yiğit'in ayrı ayrı onayını
bekler.

**Dur kuralı:** ⛔ işaretli bir madde kalırsa sonraki maddeye geçme; eski sunucu koduna dön
(`docs/deployment.md`, "Going back"). Veri kaybolmaz.

**Her madde için yaz:** geçti ya da kaldı, saat, gördüğün yazı ve varsa fotoğraf. Fotoğrafta adres,
parola ya da eşleştirme kodu görünmesin.

## 1. Yeni sunucu, eski uygulama (10 dakika)

1. ⛔ Televizyonda ZUMROS TV'yi aç. **Beklenen:** kod istemeden son kanal açılır.
2. ⛔ Üç kanal değiştir, kanal listesini, bir kategoriyi ve Favoriler'i aç. **Beklenen:** kanallar,
   numaralar ve favoriler eskisi gibi.
3. ⛔ iPhone'da siteye gir, yönetici hesabınla giriş yap. **Beklenen:** Kullanıcılar'da iki hesap,
   Cihazlar'da televizyon görünür.
4. Kaynaklarım'da kendi kaynağını ekle, **Test et**'e bas. **Beklenen:** "Sorunsuz".
5. ⛔ Kaynaklarım → **Eski ortak kaynaklar**: kaynağı Zümra'ya ver. Televizyonda Ayarlar → Uygulama →
   Kaynaklar ve hesap → **Tekrar kontrol et**. **Beklenen:** Zümra'nın kanalları aynen durur.
6. Kullanıcılar → Zümra → **Hesabı aç**. **Beklenen:** kaynakları görünür; İşlem geçmişi'nde bu
   erişim, saati ve Zümra'nın adıyla yazılıdır.
7. Zümra'nın hesabıyla (gizli sekmede) giriş yap. **Beklenen:** yalnız kendi kaynağı görünür;
   Kullanıcılar ve Cihazlar menüsü yoktur.

## 2. iPhone sayfası (10 dakika, Safari)

1. Giriş ekranında kullanıcı adı ve parola alanına dokun. **Beklenen:** sayfa kendiliğinden
   büyümez, klavye alanı kapatmaz; kayıtlı parola önerisi çalışır.
2. Paylaş → Ana Ekrana Ekle; oradan aç. **Beklenen:** sayfa açılır, giriş durur ya da bir kez
   sorulur. Hangisi olduğunu yaz.
3. Telefonu yan çevir, yazı boyutunu Ayarlar'dan büyüt. **Beklenen:** hiçbir düğme kesilmez.
4. Arkadaş ekle → Kodum → Kod üret → **Paylaş**. **Beklenen:** iPhone'un paylaşma ekranı açılır.
5. Uçak modunu aç, sayfada bir düğmeye bas, sonra kapat. **Beklenen:** anlaşılır bir hata, sonra
   kendini toparlar.

## 3. Televizyonda güncelleme: 0.2.0 → 0.3.0 (10 dakika)

1. ZUMROS TV'yi aç, bekle. **Beklenen:** önce kanal açılır, birkaç saniye sonra "Yeni sürüm hazır".
2. **GÜNCELLE**. **Beklenen:** yüzde ilerler; Android bir kez "bilinmeyen uygulama" izni, sonra
   kurulum onayı sorar.
3. ⛔ Kurulumdan sonra uygulamayı aç. **Beklenen:** eşleştirme kodu istemez; son kanal, sıralama ve
   favoriler durur; Ayarlar → Uygulama'da sürüm 0.3.0'dır.
4. Kurulum olmazsa ekrandaki başlığı yaz ve **TEKRAR DENE**'ye bir kez bas. İkinci kez de olmazsa
   **Şimdilik devam et** çıkar; uygulama eski sürümle açılmalıdır.

## 4. Televizyonda Watch Party, kumandayla (15 dakika)

1. Kanal panelini aç; başlıktaki koltuk simgesine git, OK. Geri dön; yayında iki kez **Sağ**.
   **Beklenen:** ikisi de Watch Party'yi açar, yayın arkada sürer, seçili öğe her an bellidir.
2. **Kodum**. iPhone'da Arkadaş ekle → **Kod gir** → kodu yaz → **İstek gönder**. **Beklenen:** istek
   televizyonda tuşa basmadan görünür. **Süreyi ölç.**
3. **Kabul et**. **Beklenen:** iPhone'da Zümra arkadaşların arasında.
4. **Özel oda kur** → bir ad seç → kur. iPhone'a davet gönder. **Beklenen:** iPhone'da en geç 20
   saniyede davet görünür. Sonra **Odayı kapat**.

## 5. Birlikte: iPhone ve televizyon (30 dakika)

1. Televizyonda bir kanal izlenirken iPhone'da **Özel oda kur**, Zümra'yı seç, kur. **Beklenen:**
   davet televizyonda tuşa basmadan görünür. **Süreyi üç kez ölç;** 3 saniyeyi geçen varsa yaz.
2. Aynısını televizyon ana ekrandayken (uygulama kapalı) yap. **Beklenen:** hiçbir şey görünmez;
   davet uygulama açılınca gelir. Bu bilinen sınırdır, hata değildir.
3. Televizyonda **Odaya katıl**. **Beklenen:** iPhone'da Zümra "Odada" görünür.
4. iPhone'dan üç mesaj, televizyondan bir hazır söz ve bir klavye mesajı gönder. **Beklenen:** ikisi
   de karşıda bir saniye içinde, doğru adla ve Türkçe harflerle görünür.
5. ⛔ Sohbete bir web adresi yazmayı dene. **Beklenen:** gönderilmez, uyarı çıkar.
6. **Mesaj yaz → Sesle yaz**. **Beklenen:** bir kez mikrofon izni sorulur; konuşunca yazı ekrana
   gelir; **Gönder** demeden gitmez. Üç ayrı cümle dene, yanlış yazılanları not et. Bir kez de
   dinlerken **Geri**'ye basıp hemen yeniden aç: yine dinlemeli. Olmazsa ekrandaki hata numarasını
   yaz. Düğme hiç yoksa televizyonda ses tanıma servisi yoktur; bunu yaz.
7. Mikrofon iznini reddederek bir kez daha dene. **Beklenen:** iznin nereden açılacağını söyler;
   klavye çalışmaya devam eder.
8. Karşılıklı üçer tepki gönder. **Beklenen:** ikisinde de görünür, görüntü takılmaz.
9. Televizyonda kanal değiştir. **Beklenen:** 3 saniye sonra iPhone'da "Oda şimdi" yeni kanalı
   gösterir. Bir daha değiştir ve 3 saniye dolmadan **Geri**'ye bas: odanın kanalı değişmez.
10. iPhone'un ekranını 5 dakika kilitle; bu sırada televizyondan iki mesaj gönder. **Beklenen:** ekran
    açılınca yeniden bağlanır, iki mesaj da gelir.
11. Odayı bir saat açık bırak, arada yazış. **Beklenen:** bağlantı kendiliğinden sürer.
12. Televizyonda **Odadan çık**, iPhone'da **Odayı kapat**. **Beklenen:** yayın sürer; oda ikisinde de
    listeden kalkar.

## 6. Gerçek IPTV yayını (60 dakika)

1. ⛔ Uygulamayı kapatıp aç, üç kez. **İlk görüntüye kadar geçen süreyi yaz.**
2. Kanal yukarı tuşuyla on kanal gez. **Tuştan görüntüye süreleri yaz.** **Beklenen:** her seferinde doğru
   kanal; geçilen kanalın sesi gelmez.
3. Kanal yukarıyı basılı tut, bırak. **Beklenen:** yalnız son kanal yüklenir.
4. HD bir kanalda netliğe ve dudak eşleşmesine bak; başta ve 30 dakika sonra.
5. ⛔ Bir kanalı 30 dakika izle. **Takılma, donma ve kendiliğinden kapanma sayısını yaz.** Aynısını oda açık
   ve sohbet ekrandayken 10 dakika yap.
6. Modemi 30 saniye, sonra 3 dakika kapat. **Beklenen:** yayın kendiliğinden döner ya da **Tekrar
   dene** çıkar ve çalışır; uygulama başka kanala geçmez.
7. Çalışmadığı bilinen bir kanalı aç. **Beklenen:** hata ekranı, Tekrar dene ve Kanal listesi.
8. Aynı kaynağı aynı anda iki cihazda oynat (varsa). **Beklenen:** sağlayıcının izin verdiği kadarı
   oynar. Sınırı aşınca çıkan yazıyı not et.
9. İmzalı kanal (ATV) için `docs/testing.md` §8, "A signed channel" listesini uygula.

**Bu düzenekle denenemeyen:** iki kişinin aynı kanalı iki ayrı kaynaktan izlemesi. iPhone sayfası
yayın oynatmaz; bunun için ikinci bir Android cihaz gerekir.

## 7. Bitince

- Panelde **Tanılama**'yı aç: test saatlerinde gelen oynatma hataları orada türleriyle durur.
- **İşlem geçmişi**'nde yalnız senin yaptığın işlemler olmalı.
- Sonuçları tek mesajda gönder: madde numarası, geçti/kaldı, süre, gördüğün yazı. Örnek:
  `5.1 geçti, 1,2 sn · 5.6 kaldı, düğme yok · 6.5 geçti, 1 takılma`.

| Sonuç | Ne yapılır |
|---|---|
| 1. bölümde ⛔ kaldı | Hemen eski koda dönülür |
| 3.3 kaldı | Kod isterse panelden yeniden eşleştir ve yaz. Uygulama açılmıyorsa 0.3.0 geri çekilir ve düzeltilmiş 0.3.1 hazırlanır; Android eski sürüme dönmeye izin vermez |
| 5.5, 6.1 ya da 6.5 kaldı | Sürüm genişletilmez; düzeltme beklenir |
| Diğerleri kaldı | Not alınır, sonraki sürümde düzeltilir |
