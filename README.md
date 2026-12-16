# 9 Dakika

Ayarlanabilir odaklanma döngüleri (varsayılan 9 dakika) için basit bir Android zamanlayıcı.

## Nasıl çalışır

1. Odak süresini **1–60 dakika** arasında yazarak, mola süresini **5 / 10 / 20 / 30 / 60 saniye** seçeneklerinden seçerek ayarla (varsayılan 9 dk ve 20 sn). Sayaç çalışırken ayarlar kilitlidir.
2. **Başlat** ile geri sayım başlar; kalan süre dairesel bir halkada gösterilir.
3. Süre dolunca klasik zilli çalar saat sesi kesintisiz çalar. Ses en kısıktan başlar, 9 saniyede en yükseğe çıkar. Telefon kilitliyse alarm tam ekran açılır.
4. **Alarmı Kapat** (uygulamadan ya da bildirimden) seçilen mola süresini başlatır, ardından yeni odak döngüsü otomatik başlar.
5. **Durdur** döngüyü durdurur. Yanlışlıkla kapatmayı önlemek için yalnızca odak süresinde kullanılabilir; alarm çalarken ve molada gizlidir.

Alarm bittiğinde alarm ses seviyesi kullanıcının önceki ayarına geri döner.

## Teknik notlar

- Bitiş anı `AlarmManager.setAlarmClock` ile planlanır. Telefon derin uykudayken (Doze) bile zamanında çalar ve sayaç süresince sürekli wake lock tutulmaz.
- Kalan süre her zaman bitiş anından hesaplanır, saniyeler birikerek kaymaz.
- Durum `SharedPreferences`'a kaydedilir. Sistem uygulamayı kapatsa bile alarm, servisi yeniden başlatıp kaldığı yerden devam ettirir.
- Bildirimdeki geri sayımı sistem kronometresi gösterir; bildirim her saniye yeniden gönderilmez.

## Gereksinimler

- Android 7.0 (API 24) ve üzeri
- İzinler: bildirim (Android 13+ için uygulama açılışta sorar), kesin alarm, tam ekran bildirim

## Derleme

`main` dalına her push'ta GitHub Actions debug APK'yı derler. APK'yı **Actions → son çalıştırma → Artifacts → `dokuz-dakika-apk`** bölümünden indirebilirsin.

Bilgisayarda derlemek için (Android SDK gerekli):

```bash
gradle assembleDebug
```
