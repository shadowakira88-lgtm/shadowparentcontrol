# KidLink - sambungkan app/game lain ke dompet bintang

App-app lain yang abang bina (Math World, English, dll.) boleh beri **bintang** kepada anak melalui Shadow Kid.

## Syarat
1. Ditandatangani dengan kunci yang sama (`keystore/shadowparent.jks`) kerana permission `com.shadowparent.permission.KIDLINK` ialah tahap *signature*.
2. Manifest app game:

```xml
<uses-permission android:name="com.shadowparent.permission.KIDLINK" />

<queries>
    <package android:name="com.shadowparent.kid" />
</queries>

<activity android:name=".MainActivity" android:exported="true">
    <!-- supaya Shadow Kid senaraikan game ini dan benarkan ia dibuka walaupun telefon dikunci -->
    <intent-filter>
        <action android:name="com.shadowparent.action.GAME" />
        <category android:name="android.intent.category.DEFAULT" />
    </intent-filter>
</activity>
```

## Kod (Kotlin)

```kotlin
private val LINK = Uri.parse("content://com.shadowparent.kid.link")

fun wallet(ctx: Context): Bundle? =
    ctx.contentResolver.call(LINK, "getWallet", null, null)
// ok:Boolean, name:String, stars:Long, gems:Long, earnRoom:Long   (earnRoom = baki bintang boleh dapat hari ini)

fun earnStar(ctx: Context, amount: Int, note: String): Int {
    val extras = Bundle().apply { putInt("amount", amount); putString("note", note) }
    val r = ctx.contentResolver.call(LINK, "earn", null, extras)
    return r?.getInt("granted") ?: 0       // 0 jika had harian sudah cecah / belum dipasangkan
}
```

Kegagalan: `ok=false` dengan `error` = `permission_denied` | `not_paired` | `unknown_method`.

## Peraturan
- Game hanya boleh beri **bintang** (permata hanya dari ibu bapa).
- Had harian ditetapkan oleh ibu bapa (Tetapan → Had bintang sehari dari game). `granted` mungkin kurang daripada `amount`.
- Setiap pemberian direkodkan dalam sejarah dengan nama package game sebagai sumber.
