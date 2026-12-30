package com.ioswidgets.calendar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.LruCache
import java.io.File
import java.util.Locale
import java.util.UUID

/** The pictures that come with the app. */
enum class Scene(val picture: Int, val label: Int) {
    FIREWORKS(R.drawable.cover_fireworks, R.string.fireworks),
    CHRISTMAS(R.drawable.cover_christmas, R.string.christmas),
    PARTY(R.drawable.cover_party, R.string.party),
    HEARTS(R.drawable.cover_hearts, R.string.hearts),
    TRAVEL(R.drawable.cover_travel, R.string.flight),
    BEACH(R.drawable.cover_beach, R.string.beach),
    MOUNTAINS(R.drawable.cover_mountains, R.string.mountains),
    CITY(R.drawable.cover_city, R.string.city),
}

/**
 * What an event is about: its icon, a picture that suits it, and the words in a title that give it
 * away. The first match wins, so narrower kinds come first. A word ending in * also matches longer ones.
 */
enum class Kind(val icon: Int, val label: Int, val scene: Scene?, words: String) {
    FIREWORKS(R.drawable.kind_fireworks, R.string.fireworks, Scene.FIREWORKS, "new year*,diwali,deepavali,firework*,guy fawkes"),
    TREE(R.drawable.kind_tree, R.string.christmas, Scene.CHRISTMAS, "christmas*,xmas,santa"),
    CAKE(R.drawable.kind_cake, R.string.birthday, Scene.PARTY, "birthday*,bday"),
    HEART(R.drawable.kind_heart, R.string.hearts, Scene.HEARTS, "valentine*,anniversary,wedding,marriage,engagement,date night"),
    GIFT(R.drawable.kind_gift, R.string.gift, Scene.PARTY, "gift*,present,boxing day,raksha bandhan,rakhi"),
    FLAG(R.drawable.kind_flag, R.string.flag, Scene.FIREWORKS, "independence day,republic day,national day,fourth of july,4th of july"),
    PARTY(R.drawable.kind_party, R.string.party, Scene.PARTY, "party,celebration,celebrate,holi,carnival,graduation"),
    PRAY(R.drawable.kind_pray, R.string.prayer, null, "church,temple,mosque,puja,pooja,prayer*,eid,ramadan,easter,good friday,ganesh*,navratri,navaratri,dussehra,dasara,pongal,ugadi,onam,sankranti,janmashtami,shivaratri,shivratri"),
    BEACH(R.drawable.kind_beach, R.string.beach, Scene.BEACH, "beach,island,resort,surf*,goa"),
    OUTDOORS(R.drawable.kind_outdoors, R.string.mountains, Scene.MOUNTAINS, "hike,hiking,trek*,camping,mountain*,road trip,picnic"),
    PLANE(R.drawable.kind_plane, R.string.flight, Scene.TRAVEL, "flight*,fly,flying,airport,trip,travel*,vacation"),
    TRAIN(R.drawable.kind_train, R.string.train, Scene.CITY, "train,railway,metro,bus"),
    GYM(R.drawable.kind_gym, R.string.gym, null, "gym,workout,fitness,crossfit,yoga,pilates,swim*,leg day"),
    RUN(R.drawable.kind_run, R.string.run, null, "run,running,jog*,marathon,walk,cycling"),
    TROPHY(R.drawable.kind_trophy, R.string.sport, null, "match,football,soccer,cricket,tennis,basketball,badminton,hockey,tournament,race"),
    FLAME(R.drawable.kind_flame, R.string.barbecue, null, "barbecue,bbq,bonfire,campfire,lohri"),
    FOOD(R.drawable.kind_food, R.string.food, null, "dinner,lunch,brunch,breakfast,supper,restaurant,meal,food,cook*"),
    COFFEE(R.drawable.kind_coffee, R.string.coffee, null, "coffee,tea,cafe"),
    TOOTH(R.drawable.kind_tooth, R.string.dentist, null, "dentist,dental,orthodontist"),
    PET(R.drawable.kind_pet, R.string.pet, null, "vet,dog,cat,puppy,pet"),
    HEALTH(R.drawable.kind_health, R.string.health, null, "doctor*,dr,hospital,clinic,checkup,check up,vaccin*,physio*,therapy,medical,blood test,eye test,surgery"),
    HAIR(R.drawable.kind_hair, R.string.haircut, null, "haircut,hair,barber,salon,spa"),
    MUSIC(R.drawable.kind_music, R.string.music, null, "concert,gig,music,piano,guitar,choir,band,festival"),
    FILM(R.drawable.kind_film, R.string.film, null, "movie*,film*,cinema"),
    STUDY(R.drawable.kind_study, R.string.study, null, "exam*,class,lecture,school,college,university,course,study,homework,tuition,test"),
    BOOK(R.drawable.kind_book, R.string.book, null, "book club,reading,library"),
    TICKET(R.drawable.kind_ticket, R.string.ticket, null, "theatre,theater,show,museum,ticket*,exhibition"),
    GAME(R.drawable.kind_game, R.string.game, null, "game,games,gaming,chess"),
    SHOP(R.drawable.kind_shop, R.string.shopping, null, "shopping,groceries,grocery,market,mall"),
    MONEY(R.drawable.kind_money, R.string.money, null, "bill*,pay,payment*,tax*,salary,bank,rent,invoice*,loan,emi,insurance"),
    FIX(R.drawable.kind_fix, R.string.repair, null, "repair*,fix,plumber,electrician,maintenance,servicing"),
    CAR(R.drawable.kind_car, R.string.car, null, "car,drive,driving,parking,mechanic"),
    HOME(R.drawable.kind_home, R.string.home, null, "home,house,moving,cleaning,laundry"),
    CALL(R.drawable.kind_call, R.string.video_call, null, "zoom,google meet,video call,webinar"),
    PHONE(R.drawable.kind_phone, R.string.phone, null, "call,phone,ring"),
    PEOPLE(R.drawable.kind_people, R.string.meeting, null, "meeting,meet,standup,stand up,sync,team,interview,catch up,catchup,all hands,town hall,retro*,sprint,workshop,conference,1 1"),
    WORK(R.drawable.kind_work, R.string.work, Scene.CITY, "work,office,deadline,project,launch,release,review,presentation,planning,report,client,shift,demo,offsite"),
    SLEEP(R.drawable.kind_sleep, R.string.sleep, null, "sleep,nap,bedtime"),
    STAR(R.drawable.kind_star, R.string.star, null, ""),
    EVENT(R.drawable.kind_event, R.string.event, null, "");

    private val phrases = words.split(',').filter { it.isNotEmpty() }.map { " " + if (it.endsWith("*")) it.dropLast(1) else "$it " }

    companion object {
        private val known = LruCache<String, Kind>(256)
        private val JUNK = Regex("[^\\p{L}\\p{N}]+")

        fun of(event: Event): Kind = of(event.title).takeIf { it != EVENT } ?: if (event.videoUrl != null) CALL else if (event.allDay) STAR else EVENT

        fun of(title: String): Kind = known.get(title) ?: run {
            val plain = " " + title.lowercase(Locale.ROOT).replace("'", "").replace("’", "").replace(JUNK, " ").trim() + " "
            (entries.find { kind -> kind.phrases.any { it in plain } } ?: EVENT).also { known.put(title, it) }
        }
    }
}

/** What fills the top of an event's page. */
sealed interface Cover {
    /** Chosen to suit the title. */
    data object Auto : Cover
    data object None : Cover

    /** The event's own colour with its icon. */
    data object Tinted : Cover
    data class Picture(val scene: Scene) : Cover
    data class Photo(val file: String) : Cover
}

/** The icon and picture given to an event. Nulls and [Cover.Auto] follow its title. */
data class Look(val kind: Kind? = null, val cover: Cover = Cover.Auto) {
    /** Never [Cover.Auto]. */
    fun coverFor(automatic: Kind): Cover =
        if (cover != Cover.Auto) cover else (kind ?: automatic).scene?.let { Cover.Picture(it) } ?: Cover.Tinted
}

/**
 * Remembers looks by event. They stay on this phone: Android's calendar has nowhere to put a picture
 * that would reach Google.
 */
class Looks(private val context: Context) {
    private val store = context.getSharedPreferences("looks", Context.MODE_PRIVATE)
    private val folder get() = File(context.filesDir, "covers")

    fun of(event: Long): Look {
        val (kind, cover) = store.getString("$event", null)?.split('|')?.takeIf { it.size == 2 } ?: return Look()
        return Look(Kind.entries.find { it.name == kind }, read(cover))
    }

    private fun read(cover: String): Cover = when {
        cover == "none" -> Cover.None
        cover == "tinted" -> Cover.Tinted
        cover.startsWith("photo:") -> Cover.Photo(cover.substring(6))
        else -> Scene.entries.find { it.name == cover }?.let { Cover.Picture(it) } ?: Cover.Auto
    }

    private fun write(cover: Cover) = when (cover) {
        Cover.Auto -> ""
        Cover.None -> "none"
        Cover.Tinted -> "tinted"
        is Cover.Picture -> cover.scene.name
        is Cover.Photo -> "photo:${cover.file}"
    }

    fun set(event: Long, look: Look) {
        if (look == of(event)) return
        val edit = store.edit()
        if (look == Look()) edit.remove("$event") else edit.putString("$event", "${look.kind?.name.orEmpty()}|${write(look.cover)}")
        edit.apply()
        tidy()
    }

    /** For an event that is stored anew, or split off from its series. */
    fun copy(from: Long, to: Long) = set(to, of(from))

    fun forget(event: Long) = set(event, Look())

    /** Deletes photos that no event uses. New ones get a day, as their event may not be saved yet. */
    private fun tidy() {
        val used = store.all.values.mapNotNull { (it as? String)?.substringAfter("photo:", "") }.toSet()
        val old = System.currentTimeMillis() - 86_400_000
        folder.listFiles()?.filter { it.name !in used && it.lastModified() < old }?.forEach { it.delete() }
    }

    fun file(photo: Cover.Photo) = File(folder, photo.file)

    /** Keeps a small copy of [from], so that it still shows when the original is gone. */
    fun keep(from: Uri): Cover.Photo {
        val picture = decode(from)
        folder.mkdirs()
        val photo = Cover.Photo("${UUID.randomUUID()}.jpg")
        file(photo).outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 84, it) }
        return photo
    }

    private fun decode(from: Uri): Bitmap {
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, from)) { decoder, info, _ ->
                val scale = PHOTO.toFloat() / minOf(info.size.width, info.size.height)
                if (scale < 1) decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        val resolver = context.contentResolver
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(from).use { BitmapFactory.decodeStream(it, null, size) }
        val options = BitmapFactory.Options().apply { inSampleSize = maxOf(1, minOf(size.outWidth, size.outHeight) / PHOTO) }
        val picture = resolver.openInputStream(from).use { BitmapFactory.decodeStream(it, null, options) } ?: error("Not a picture")
        val turn = when (resolver.openInputStream(from)!!.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) }) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return picture
        }
        return Bitmap.createBitmap(picture, 0, 0, picture.width, picture.height, Matrix().apply { postRotate(turn) }, true)
    }

    private companion object {
        /** Pixels along the shorter side. */
        const val PHOTO = 1080
    }
}
