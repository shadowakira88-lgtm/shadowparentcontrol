# Setup (sekali sahaja) / One-time setup

Semua dibuat dari telefon pun boleh. / Everything can be done from a phone browser.

## 1. Firebase (percuma / free Spark plan)

1. Buka <https://console.firebase.google.com> → **Add project** → nama `shadowparentcontrol` (Analytics boleh off).
2. **Project settings → Your apps → Add app → Android**
   - Pertama: package name `com.shadowparent.parent` → Register app.
   - Kemudian tambah satu lagi Android app: `com.shadowparent.kid`.
3. Dalam **Project settings**, muat turun `google-services.json` (fail ini mengandungi kedua-dua app).
4. **Build → Authentication → Get started → Sign-in method**: hidupkan **Email/Password** dan **Anonymous**.
5. **Build → Firestore Database → Create database** → pilih lokasi (contoh `asia-southeast1` Singapore) → mod **production**.
6. **Firestore → Rules**: salin seluruh isi fail [`firestore.rules`](../firestore.rules) → **Publish**.

Tiada Cloud Functions / pelan berbayar diperlukan.

## 2. GitHub secret

Repo → **Settings → Secrets and variables → Actions → New repository secret**

| Name | Value |
|------|-------|
| `GOOGLE_SERVICES_JSON` | tampal **seluruh isi** `google-services.json` (atau versi base64) |

Kemudian **Actions → Build Shadow Parent Control → Run workflow**.
Bila siap, APK ada di **Releases** (`parent.apk` dan `kid.apk`) dan juga di Artifacts.

Tanpa secret ini, build tetap berjalan dengan konfigurasi palsu (hanya untuk semak kod boleh compile) dan **tidak** menerbitkan release.

## 3. Pasang

- Telefon ibu bapa: pasang `parent.apk`.
- Telefon anak: pasang `kid.apk`.
- Parent: daftar akaun → nama keluarga + PIN → **Tambah anak** → kod 6 digit.
- Kid: masukkan kod → ikut **Sudut ibu bapa → Tetapan perlindungan** (Pentadbir peranti → Bateri → Kebolehcapaian *terakhir*).

### Penting di telefon anak (Android 13 ke atas / Redmi / Xiaomi)

- **Tetapan terhad**: app yang dipasang dari APK (bukan Play Store) tidak dibenarkan menghidupkan Kebolehcapaian pada mulanya. Jika suis kelabu: **Tetapan → App → Shadow Kid → menu ⋮ (kanan atas) → Benarkan tetapan terhad**, kemudian hidupkan semula. (Butang *Buka Maklumat app* ada dalam Sudut ibu bapa.)
- **Redmi / Xiaomi / HyperOS**: hidupkan **Autostart** untuk Shadow Kid, dan **Penjimat bateri → Tiada sekatan**. Kunci app dalam senarai Recent supaya tidak ditutup.
- Selepas pairing, telefon anak ada **sesi ibu bapa 15 minit** supaya semua tetapan di atas boleh disiapkan. Selepas itu Tetapan sentiasa disekat tanpa PIN.

## 4. Kemas kini dalam app

Setiap push ke `main` menerbitkan release baharu `v1.0.<nombor build>`. Dalam app: **Tetapan → Semak kemas kini** (parent) atau **Sudut ibu bapa → Kemas kini** (kid). Android akan minta kebenaran "pasang app tidak dikenali" sekali sahaja.

## 5. (Pilihan) Kunci tandatangan sendiri

Secara lalai kedua-dua app ditandatangani dengan `keystore/shadowparent.jks` (dalam repo, supaya kemas kini sentiasa boleh dipasang atas versi lama). Untuk keselamatan lebih baik, jana keystore sendiri dan letak di secrets: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. **Ingat**: menukar kunci bermakna app mesti dinyahpasang dan dipasang semula sekali.
