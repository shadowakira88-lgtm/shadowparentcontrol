# Shadow Parent Control

Kawalan masa skrin untuk anak-anak kita. App Android dalam satu repo:

| App | Pakej | Untuk |
|-----|-------|-------|
| **Shadow Parent** (`parent/`) | `com.shadowparent.parent` | telefon ibu bapa |
| **Shadow Kid** (`kid/`) | `com.shadowparent.kid` | telefon anak |
| **Family Installer** (`installer/`) | `com.shadowparent.installer` | senarai semua app keluarga: Pasang / Update / Buka, dan notifikasi bila ada app baharu atau update |
| `core/` | | kod dikongsi: model, Supabase, PIN, bahasa, kemas kini |

## Ciri

- Senarai anak = telefon yang dipasangkan (kod 6 digit).
- Kunci / buka serta-merta dari telefon ibu bapa; atau guna **PIN keluarga** terus di telefon anak (Sudut ibu bapa).
- Beri masa (15/30/60/120 minit atau tersuai), atau **buka sehingga jam tertentu**.
- **Jadual kunci automatik** (solat, tidur) — mengatasi masa yang dibeli.
- **App dibenarkan** — buka separa walaupun telefon dikunci.
- Ekonomi **bintang ⭐ dan permata 💎**: nilai ditetapkan ibu bapa (lalai 1⭐ = 60 minit, 1💎 = 24 jam). Anak tebus sendiri.
- Dapat bintang dari game (ada Latihan Matematik terbina dalam) dan **tugasan** (kemas rumah +20⭐); **denda** (bangun lambat −5⭐). Semua direkod dalam sejarah.
- Bahasa Melayu dan English (tukar dalam app).
- Kemas kini terus dalam app daripada GitHub Releases.
- **KidLink**: app lain boleh beri bintang — lihat [docs/KIDLINK.md](docs/KIDLINK.md).

## Cara guna

Ikut [docs/SETUP.md](docs/SETUP.md) (Supabase sudah siap, tiada secret diperlukan). Setiap push ke `main` membina dan menerbitkan APK di Releases.

## Bagaimana kunci berfungsi

Shadow Kid menggunakan **AccessibilityService** untuk mengetahui app di hadapan. Bila telefon dikunci dan app tidak dibenarkan, anak dihantar ke skrin utama dengan mesej. Settings dan pemasang app sentiasa disekat kecuali dalam *sesi ibu bapa* (selepas PIN), dan **Device Admin** menghalang nyahpasang. Masa dipercayai daripada pelayan (bukan jam telefon), jadi menukar jam tidak membantu.

Had yang jujur: ini bukan mod Device Owner. Anak yang mahir boleh cuba cara lain (contoh: Safe Mode). Parent akan nampak amaran jika perlindungan dimatikan atau telefon tidak melapor.

## Struktur data

Supabase (Postgres). Lihat `supabase/migrations/` untuk jadual, peraturan akses (RLS) dan fungsi, serta komen di `core/.../Repo.kt`.

- Ibu bapa log masuk dengan e-mel + kata laluan; RLS memastikan setiap keluarga hanya nampak data sendiri.
- Telefon anak tiada akaun. Selepas pairing ia memegang token rahsia (disimpan sebagai hash di pelayan) dan hanya boleh memanggil fungsi `sp_kid_*`.
- Anak menebus / mendapat bintang walaupun luar talian: tindakan disimpan dahulu di telefon, kemudian dihantar. Pelayan menyemak baki dan had harian, dan setiap tindakan ada ID supaya tidak dikira dua kali.
- Perubahan dari telefon ibu bapa sampai ke telefon anak dalam lebih kurang 10 saat (semakan berkala, bukan push).

## Family Installer

Senarai app keluarga ada dalam `installer/src/main/assets/apps.json`. App membacanya terus dari GitHub, jadi **app baharu = tambah satu entri dan commit** (tak perlu bina installer baharu):

```json
{ "name": "Nama App", "pkg": "com.contoh.app", "repo": "shadowakira88-lgtm/repo", "asset": "app.apk", "desc": "Fungsi app" }
```

Setiap 3 jam Family Installer menyemak di latar belakang dan menghantar notifikasi bila ada app baharu dalam senarai atau versi baharu untuk app yang dipasang (sekali sahaja bagi setiap versi). Ia sentiasa menjadi baris pertama dalam senarai dan mengemas kini dirinya sendiri. Rujukan reka bentuk: Elena Installer (repo `elenainstaller`); Family Installer **tidak** ada dalam senarai Elena Installer.

Setiap app mesti menerbitkan APK dalam GitHub Release dan ditandatangani dengan kunci yang sama setiap kali (kunci kongsi `keystore/shadowparent.jks`).
