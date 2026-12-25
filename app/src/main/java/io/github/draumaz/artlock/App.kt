package io.github.draumaz.artlock

import android.app.Application
import io.github.draumaz.artlock.data.local.WallpaperStateStore
import io.github.draumaz.artlock.data.remote.ItunesApi
import io.github.draumaz.artlock.data.repository.ArtworkRepository
import io.github.draumaz.artlock.data.repository.ArtworkRepositoryImpl
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

class App : Application() {

    lateinit var artworkRepository: ArtworkRepository
        private set

    lateinit var wallpaperStateStore: WallpaperStateStore
        private set

    lateinit var okHttpClient: OkHttpClient
        private set

    override fun onCreate() {
        super.onCreate()

        okHttpClient = OkHttpClient()

        val retrofitItunes = Retrofit.Builder()
            .baseUrl("https://itunes.apple.com/")
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
        val itunesApi = retrofitItunes.create(ItunesApi::class.java)

        wallpaperStateStore = WallpaperStateStore(this)

        artworkRepository = ArtworkRepositoryImpl(itunesApi)
    }
}