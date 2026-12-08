package com.example.myapplication

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException

class SeriesDetailActivity : BaseActivity() {

    private val baseUrl: String get() = IptvServiceConfig.baseUrl(this)
    private val client = OkHttpClient()

    private lateinit var rvSeasons: RecyclerView
    private lateinit var rvEpisodes: RecyclerView
    private lateinit var btnToggleFav: Button

    private var seasonsMap = mutableMapOf<String, List<EpisodeItem>>()
    private var seriesId: Int = 0
    private var seriesName: String = ""
    private var user = ""
    private var pass = ""

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_series_details)

        val prefs = getSharedPreferences("iptv_login_prefs", Context.MODE_PRIVATE)
        user = prefs.getString("SAVED_USER", "").orEmpty()
        pass = prefs.getString("SAVED_PASS", "").orEmpty()

        seriesId = intent.getIntExtra("SERIES_ID", 0)
        seriesName = intent.getStringExtra("SERIES_NAME") ?: ""
        val cover = intent.getStringExtra("SERIES_COVER")
        val plot = intent.getStringExtra("SERIES_PLOT") ?: ""

        val ivCover = findViewById<ImageView>(R.id.ivDetailCover)
        val tvTitle = findViewById<TextView>(R.id.tvDetailTitle)
        val tvPlot = findViewById<TextView>(R.id.tvDetailPlot)
        btnToggleFav = findViewById(R.id.btnToggleSeriesFav)

        tvTitle.text = seriesName
        tvPlot.text = if (plot.isNotEmpty()) plot else "Sem descrição disponível."
        if (!cover.isNullOrEmpty()) {
            Glide.with(this).load(cover).into(ivCover)
        }

        atualizarTextoBotaoFav()

        btnToggleFav.setOnClickListener {
            alternarFavoritoSerie()
        }
        btnToggleFav.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                v.animate().scaleX(1.06f).scaleY(1.06f).setDuration(140).start()
                v.elevation = dp(8).toFloat()
            } else {
                v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(140).start()
                v.elevation = 0f
            }
        }

        rvSeasons = findViewById(R.id.rvSeasons)
        rvEpisodes = findViewById(R.id.rvEpisodes)

        rvSeasons.layoutManager = LinearLayoutManager(this)
        rvEpisodes.layoutManager = LinearLayoutManager(this)

        carregarDetalhesSerie(seriesId)

        findViewById<ImageButton>(R.id.btnBackSeriesDetail)?.apply {
            setOnClickListener { finish() }
            foreground = null
            outlineProvider = null
            elevation = 0f
            stateListAnimator = null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                defaultFocusHighlightEnabled = false
            }
            setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    v.animate().scaleX(1.08f).scaleY(1.08f).setDuration(120).start()
                } else {
                    v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120).start()
                }
            }
        }
    }

    private fun alternarFavoritoSerie() {
        val favPrefs = getSharedPreferences("series_fav_prefs", Context.MODE_PRIVATE)
        val setAtual = favPrefs.getStringSet("fav_ids", emptySet())?.toMutableSet() ?: mutableSetOf()
        val idStr = seriesId.toString()

        if (setAtual.contains(idStr)) {
            setAtual.remove(idStr)
            Toast.makeText(this, "$seriesName removida dos favoritos", Toast.LENGTH_SHORT).show()
        } else {
            setAtual.add(idStr)
            Toast.makeText(this, "$seriesName adicionada aos favoritos!", Toast.LENGTH_SHORT).show()
        }

        favPrefs.edit().putStringSet("fav_ids", setAtual).apply()
        atualizarTextoBotaoFav()
    }

    private fun atualizarTextoBotaoFav() {
        val favPrefs = getSharedPreferences("series_fav_prefs", Context.MODE_PRIVATE)
        val favIds = favPrefs.getStringSet("fav_ids", emptySet()) ?: emptySet()
        val isFav = favIds.contains(seriesId.toString())

        btnToggleFav.text = if (isFav) getString(R.string.remove_favorite_series) else getString(R.string.add_favorite_series)
    }

    private fun carregarDetalhesSerie(seriesId: Int) {
        val url = "$baseUrl/player_api.php?username=$user&password=$pass&action=get_series_info&series_id=$seriesId"
        val req = Request.Builder().url(url).header("User-Agent", IptvServiceConfig.getUserAgent(this@SeriesDetailActivity)).build()

        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                runOnUiThread {
                    Toast.makeText(this@SeriesDetailActivity, "Erro ao carregar episódios", Toast.LENGTH_SHORT).show()
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val corpo = response.body?.string() ?: return
                try {
                    val json = JSONObject(corpo)
                    val episodesObj = json.optJSONObject("episodes") ?: JSONObject()

                    val mapTemporadas = mutableMapOf<String, List<EpisodeItem>>()
                    val keys = episodesObj.keys()

                    while (keys.hasNext()) {
                        val seasonKey = keys.next()
                        val array = episodesObj.getJSONArray(seasonKey)
                        val listaEp = mutableListOf<EpisodeItem>()

                        for (i in 0 until array.length()) {
                            val ep = array.getJSONObject(i)
                            listaEp.add(
                                EpisodeItem(
                                    id = ep.optString("id"),
                                    episodeNum = ep.opt("episode_num"),
                                    title = ep.optString("title", getString(R.string.episode_prefix, "${i + 1}")),
                                    containerExtension = ep.optString("container_extension", "mp4"),
                                    season = ep.optInt("season", seasonKey.toIntOrNull() ?: 1),
                                    plot = ep.optString("plot")
                                )
                            )
                        }
                        mapTemporadas[getString(R.string.season_prefix, seasonKey)] = listaEp
                    }

                    seasonsMap = mapTemporadas
                    val listaNomesSeasons = mapTemporadas.keys.toList()

                    runOnUiThread {
                        rvSeasons.adapter = SeasonAdapter(listaNomesSeasons) { seasonKey ->
                            val eps = seasonsMap[seasonKey] ?: emptyList()
                            rvEpisodes.adapter = EpisodeAdapter(eps) { ep ->
                                tocarEpisodio(ep, eps)
                            }
                        }

                        if (listaNomesSeasons.isNotEmpty()) {
                            val firstSeason = listaNomesSeasons[0]
                            val eps = seasonsMap[firstSeason] ?: emptyList()
                            rvEpisodes.adapter = EpisodeAdapter(eps) { ep ->
                                tocarEpisodio(ep, eps)
                            }
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        Toast.makeText(this@SeriesDetailActivity, "Erro ao processar episódios", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        })
    }

    private fun tocarEpisodio(ep: EpisodeItem, listaEpsTemporada: List<EpisodeItem>) {
        val ext = ep.containerExtension ?: "mp4"
        val videoUrl = "$baseUrl/series/$user/$pass/${ep.id}.$ext"

        val listaUrls = ArrayList(listaEpsTemporada.map { item ->
            val eExt = item.containerExtension ?: "mp4"
            "$baseUrl/series/$user/$pass/${item.id}.$eExt"
        })
        val indexAtual = listaEpsTemporada.indexOfFirst { it.id == ep.id }.coerceAtLeast(0)

        val intent = Intent(this, VodPlayerActivity::class.java).apply {
            putExtra("STREAM_URL", videoUrl)
            putExtra("STREAM_TITLE", ep.title)
            putExtra("STREAM_ID", ep.id.toIntOrNull() ?: 0)
            putExtra("IS_SERIES", true)
            putStringArrayListExtra("EPISODE_URLS", listaUrls)
            putExtra("CURRENT_EPISODE_INDEX", indexAtual)
        }
        startActivity(intent)
    }

    inner class SeasonAdapter(
        private val list: List<String>,
        private val onClick: (String) -> Unit
    ) : RecyclerView.Adapter<SeasonAdapter.ViewHolder>() {

        private var selectedPosition = 0

        inner class ViewHolder(v: View) : RecyclerView.ViewHolder(v) {
            val tv: TextView = v.findViewById(R.id.tvSeasonTitle)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_season, parent, false)
            return ViewHolder(v)
        }

        override fun getItemCount() = list.size

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = list[position]
            holder.tv.text = item

            val updateSeasonBg: (Boolean) -> Unit = { hasFocus ->
                val currentSelected = holder.bindingAdapterPosition == selectedPosition
                val ctx = holder.itemView.context
                holder.tv.background = GradientDrawable().apply {
                    if (hasFocus) {
                        setColor(AppThemeColors.mapColor(ctx, 0xFF2A4365.toInt()))
                        setStroke(dp(2), AppThemeColors.mapColor(ctx, 0xFF42D6E8.toInt()))
                        cornerRadius = dp(8).toFloat()
                    } else if (currentSelected) {
                        setColor(AppThemeColors.mapColor(ctx, 0xFF1E2836.toInt()))
                        cornerRadius = dp(8).toFloat()
                    } else {
                        setColor(0x00000000)
                    }
                }
                if (hasFocus) {
                    holder.itemView.animate().scaleX(1.03f).scaleY(1.03f).setDuration(120).start()
                    holder.itemView.elevation = dp(4).toFloat()
                } else {
                    holder.itemView.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120).start()
                    holder.itemView.elevation = 0f
                }
            }
            updateSeasonBg(holder.itemView.isFocused)

            holder.itemView.onFocusChangeListener = View.OnFocusChangeListener { _, hasFocus ->
                updateSeasonBg(hasFocus)
            }

            holder.itemView.setOnClickListener {
                val prev = selectedPosition
                selectedPosition = holder.bindingAdapterPosition
                if (selectedPosition != RecyclerView.NO_POSITION) {
                    notifyItemChanged(prev)
                    notifyItemChanged(selectedPosition)
                    onClick(item)
                }
            }
        }
    }

    inner class EpisodeAdapter(
        private val list: List<EpisodeItem>,
        private val onClick: (EpisodeItem) -> Unit
    ) : RecyclerView.Adapter<EpisodeAdapter.ViewHolder>() {

        inner class ViewHolder(v: View) : RecyclerView.ViewHolder(v) {
            val tvNum: TextView = v.findViewById(R.id.tvEpisodeNumber)
            val tvTitle: TextView = v.findViewById(R.id.tvEpisodeTitle)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_episode, parent, false)
            return ViewHolder(v)
        }

        override fun getItemCount() = list.size

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val ep = list[position]
            holder.tvNum.text = "EP ${ep.episodeNum ?: (position + 1)}"
            holder.tvTitle.text = ep.title

            val updateEpBg: (Boolean) -> Unit = { hasFocus ->
                val ctx = holder.itemView.context
                holder.itemView.background = GradientDrawable().apply {
                    if (hasFocus) {
                        setColor(AppThemeColors.mapColor(ctx, 0xFF2A4365.toInt()))
                        setStroke(dp(2), AppThemeColors.mapColor(ctx, 0xFF42D6E8.toInt()))
                        cornerRadius = dp(8).toFloat()
                    } else {
                        setColor(0x00000000)
                    }
                }
                if (hasFocus) {
                    holder.itemView.animate().scaleX(1.02f).scaleY(1.02f).setDuration(120).start()
                    holder.itemView.elevation = dp(4).toFloat()
                } else {
                    holder.itemView.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120).start()
                    holder.itemView.elevation = 0f
                }
            }
            updateEpBg(holder.itemView.isFocused)

            holder.itemView.onFocusChangeListener = View.OnFocusChangeListener { _, hasFocus ->
                updateEpBg(hasFocus)
            }

            holder.itemView.setOnClickListener { onClick(ep) }
        }
    }
}
