package com.example.myapplication

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

class SeriesActivity : BaseActivity() {

    private val baseUrl: String get() = IptvServiceConfig.baseUrl(this)
    private val client = OkHttpClient()
    private val gson = Gson()

    private lateinit var rvCategories: RecyclerView
    private lateinit var rvSeries: RecyclerView
    private lateinit var etSearch: EditText

    private var allSeriesInCat: List<SeriesItem> = emptyList()
    private val allSeriesCache = mutableListOf<SeriesItem>() // Cache geral para os Favoritos
    private var seriesFavIdsCache: Set<String> = emptySet()
    private var isFetchingAllSeries = false
    private var seriesAdapter: SeriesGridAdapter? = null
    private var lastClickedSeriesId: Int = -1

    private fun carregarCacheDiscoSeExistir() {
        if (allSeriesCache.isNotEmpty()) return
        try {
            val cacheFile = java.io.File(cacheDir, "vod_series_cache.json")
            if (cacheFile.exists() && cacheFile.length() > 0) {
                val type = object : TypeToken<List<SeriesItem>>() {}.type
                val series: List<SeriesItem>? = java.io.FileReader(cacheFile).use { reader ->
                    gson.fromJson(reader, type)
                }
                if (!series.isNullOrEmpty()) {
                    allSeriesCache.clear()
                    allSeriesCache.addAll(series)
                }
            }
        } catch (_: Exception) {}
    }

    private var currentCategoryId = ""
    private var categoriasCache: List<SeriesCategory> = emptyList()
    private var user = ""
    private var pass = ""

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun parseTimestamp(value: String?): Long {
        if (value.isNullOrBlank()) return 0L
        val num = value.toLongOrNull()
        if (num != null) {
            return if (num > 100_000_000_000L) num / 1000L else num
        }
        if (!value.contains("-")) return 0L
        return try {
            if (value.contains(":")) {
                java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).parse(value)?.time?.div(1000) ?: 0L
            } else {
                java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(value)?.time?.div(1000) ?: 0L
            }
        } catch (_: Exception) {
            0L
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_series)

        // Botão para sair da atividade e regressar ao menu principal (com foco limpo)
        findViewById<ImageButton>(R.id.btnBackSeries)?.apply {
            setOnClickListener { finish() }
            isFocusable = true
            isFocusableInTouchMode = false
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
            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            rvCategories.post {
                                rvCategories.scrollToPosition(0)
                                rvCategories.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                            }
                            return@setOnKeyListener true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (etSearch.visibility == View.VISIBLE) {
                                etSearch.requestFocus()
                            } else {
                                rvSeries.requestFocus()
                            }
                            return@setOnKeyListener true
                        }
                    }
                }
                false
            }
        }

        val prefs = getSharedPreferences("iptv_login_prefs", Context.MODE_PRIVATE)
        user = prefs.getString("SAVED_USER", "").orEmpty()
        pass = prefs.getString("SAVED_PASS", "").orEmpty()

        rvCategories = findViewById(R.id.rvSeriesCategories)
        rvSeries = findViewById(R.id.rvSeriesGrid)
        etSearch = findViewById(R.id.etSearchSeries)

        rvCategories.itemAnimator = null
        rvSeries.itemAnimator = null
        rvCategories.setHasFixedSize(true)
        rvSeries.setHasFixedSize(true)

        rvCategories.layoutManager = LinearLayoutManager(this)
        rvSeries.layoutManager = GridLayoutManager(this, if (AppThemeColors.isPereiraTheme(this)) 6 else 5)

        carregarCacheDiscoSeExistir()
        carregarCategoriasSeries()

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                lastClickedSeriesId = -1
                aplicarFiltroPesquisa()
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })
    }

    override fun onResume() {
        super.onResume()
        val favPrefs = getSharedPreferences("series_fav_prefs", Context.MODE_PRIVATE)
        seriesFavIdsCache = favPrefs.getStringSet("fav_ids", emptySet()) ?: emptySet()
        when (currentCategoryId) {
            "ALL_SERIES" -> carregarTodasSeries()
            "FAVORITES" -> carregarFavoritosSeries()
            "RECENT" -> carregarRecentesSeries()
            else -> {
                seriesAdapter?.notifyDataSetChanged()
                focarUltimaSerie()
            }
        }
    }

    private fun carregarCategoriasSeries() {
        val url = "$baseUrl/player_api.php?username=$user&password=$pass&action=get_series_categories"
        val req = Request.Builder().url(url).header("User-Agent", IptvServiceConfig.getUserAgent(this@SeriesActivity)).build()

        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                runOnUiThread {
                    Toast.makeText(this@SeriesActivity, "Erro ao carregar categorias de séries", Toast.LENGTH_SHORT).show()
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val json = response.body?.string() ?: return
                try {
                    val type = object : TypeToken<List<SeriesCategory>>() {}.type
                    val categoriasRemotas: List<SeriesCategory> = gson.fromJson(json, type)

                    val categoriasCompletas = mutableListOf<SeriesCategory>()
                    categoriasCompletas.add(SeriesCategory("RECENT", getString(R.string.category_recent)))
                    categoriasCompletas.add(SeriesCategory("FAVORITES", getString(R.string.category_favorites)))
                    categoriasCompletas.add(SeriesCategory("ALL_SERIES", "🌟 TODAS AS SÉRIES"))
                    categoriasCompletas.addAll(categoriasRemotas)
                    categoriasCache = categoriasCompletas

                    runOnUiThread {
                        val initialPos = 0
                        rvCategories.adapter = SeriesCategoryAdapter(categoriasCompletas, initialPos) { cat ->
                            if (ParentalControlManager.isParentalControlEnabled(this@SeriesActivity) &&
                                ParentalControlManager.isAdultCategory(cat.categoryName) &&
                                !ParentalControlManager.isCategoryUnlocked(cat.categoryId)
                            ) {
                                ParentalControlManager.promptPin(
                                    activity = this@SeriesActivity,
                                    categoryName = cat.categoryName,
                                    onCorrect = {
                                        ParentalControlManager.unlockCategory(cat.categoryId)
                                        (rvCategories.adapter as? SeriesCategoryAdapter)?.selecionarPorId(cat.categoryId)
                                        tratarSelecaoCategoria(cat.categoryId)
                                    },
                                    onCancel = {
                                        (rvCategories.adapter as? SeriesCategoryAdapter)?.selecionarPorId(currentCategoryId)
                                    }
                                )
                                return@SeriesCategoryAdapter
                            }
                            tratarSelecaoCategoria(cat.categoryId)
                        }
                        tratarSelecaoCategoria("RECENT")
                        rvCategories.postDelayed({
                            val vh = rvCategories.findViewHolderForAdapterPosition(initialPos)
                            if (vh != null) {
                                vh.itemView.requestFocus()
                            } else {
                                rvCategories.scrollToPosition(initialPos)
                                rvCategories.postDelayed({
                                    rvCategories.findViewHolderForAdapterPosition(initialPos)?.itemView?.requestFocus()
                                }, 80)
                            }
                        }, 100)
                        carregarContadoresSeries()
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        Toast.makeText(this@SeriesActivity, "Erro no formato de categorias", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        })
    }

    private fun carregarContadoresSeries() {
        if (isFetchingAllSeries) return
        isFetchingAllSeries = true
        val url = "$baseUrl/player_api.php?username=$user&password=$pass&action=get_series"
        val req = Request.Builder().url(url).header("User-Agent", IptvServiceConfig.getUserAgent(this@SeriesActivity)).build()
        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                isFetchingAllSeries = false
            }
            override fun onResponse(call: Call, response: Response) {
                isFetchingAllSeries = false
                val json = response.body?.string() ?: return
                try {
                    val type = object : TypeToken<List<SeriesItem>>() {}.type
                    val series: List<SeriesItem> = gson.fromJson(json, type)
                    allSeriesCache.clear()
                    allSeriesCache.addAll(series)
                    try {
                        java.io.File(cacheDir, "vod_series_cache.json").writeText(json)
                    } catch (_: Exception) {}
                    val counts = series.mapNotNull { it.categoryId }.groupingBy { it }.eachCount().toMutableMap()
                    counts["ALL_SERIES"] = series.size
                    counts["RECENT"] = minOf(100, series.size)
                    CategoryCountHelper.saveSeriesCounts(this@SeriesActivity, counts)
                    runOnUiThread {
                        (rvCategories.adapter as? SeriesCategoryAdapter)?.atualizarTextosVisiveis()
                        if (currentCategoryId == "ALL_SERIES") {
                            carregarTodasSeries()
                        } else if (currentCategoryId == "RECENT") {
                            carregarRecentesSeries()
                        }
                    }
                } catch (_: Exception) {}
            }
        })
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT &&
            rvSeries.hasFocus()) {
            val focused = currentFocus
            val nextFocus = android.view.FocusFinder.getInstance().findNextFocus(
                window.decorView as ViewGroup, focused, View.FOCUS_LEFT
            )
            if (nextFocus != null && isDescendantOf(nextFocus, rvCategories)) {
                focarPastaSelecionada()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun isDescendantOf(child: View, parent: View): Boolean {
        var current: android.view.ViewParent? = child.parent
        while (current != null) {
            if (current == parent) return true
            current = current.parent
        }
        return false
    }

    private fun focarPastaSelecionada() {
        val categoryAdapter = rvCategories.adapter as? SeriesCategoryAdapter ?: return
        val position = categoryAdapter.posicaoSelecionada()
        if (position == RecyclerView.NO_POSITION) return

        rvCategories.post {
            rvCategories.scrollToPosition(position)
            rvCategories.post {
                val item = rvCategories.findViewHolderForAdapterPosition(position)?.itemView
                if (item != null && !item.hasFocus()) {
                    item.requestFocus()
                }
            }
        }
    }

    private fun focarUltimaSerie() {
        val targetId = lastClickedSeriesId
        if (targetId == -1) return
        val adapter = seriesAdapter ?: return
        val pos = adapter.getLista().indexOfFirst { it.seriesId == targetId }
        if (pos >= 0) {
            rvSeries.post {
                rvSeries.scrollToPosition(pos)
                rvSeries.postDelayed({
                    val vh = rvSeries.findViewHolderForAdapterPosition(pos)
                    if (vh != null) {
                        vh.itemView.requestFocus()
                    } else {
                        rvSeries.scrollToPosition(pos)
                        rvSeries.postDelayed({
                            rvSeries.findViewHolderForAdapterPosition(pos)?.itemView?.requestFocus()
                        }, 80)
                    }
                }, 80)
            }
        }
    }

    private fun tratarSelecaoCategoria(catId: String) {
        lastClickedSeriesId = -1
        currentCategoryId = catId
        (rvSeries.layoutManager as? GridLayoutManager)?.scrollToPositionWithOffset(0, 0)
        rvSeries.scrollToPosition(0)
        val isAll = (catId == "ALL_SERIES")
        etSearch.visibility = if (isAll) View.VISIBLE else View.GONE

        when (catId) {
            "ALL_SERIES" -> carregarTodasSeries()
            "FAVORITES" -> carregarFavoritosSeries()
            "RECENT" -> carregarRecentesSeries()
            else -> carregarSeriesDaCategoria(catId)
        }
        focarPastaSelecionada()
    }

    private fun carregarTodasSeries() {
        if (allSeriesCache.isNotEmpty()) {
            allSeriesInCat = allSeriesCache.sortedBy { it.name.lowercase() }
            aplicarFiltroPesquisa()
        } else {
            val url = "$baseUrl/player_api.php?username=$user&password=$pass&action=get_series"
            val req = Request.Builder().url(url).header("User-Agent", IptvServiceConfig.getUserAgent(this@SeriesActivity)).build()
            client.newCall(req).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    runOnUiThread {
                        Toast.makeText(this@SeriesActivity, "Erro ao carregar séries", Toast.LENGTH_SHORT).show()
                    }
                }
                override fun onResponse(call: Call, response: Response) {
                    val json = response.body?.string() ?: return
                    try {
                        val type = object : TypeToken<List<SeriesItem>>() {}.type
                        val series: List<SeriesItem> = gson.fromJson(json, type)
                        runOnUiThread {
                            allSeriesCache.clear()
                            allSeriesCache.addAll(series)
                            val counts = series.mapNotNull { it.categoryId }.groupingBy { it }.eachCount().toMutableMap()
                            counts["ALL_SERIES"] = series.size
                            counts["RECENT"] = minOf(40, series.size)
                            CategoryCountHelper.saveSeriesCounts(this@SeriesActivity, counts)
                            (rvCategories.adapter as? SeriesCategoryAdapter)?.atualizarTextosVisiveis()

                            allSeriesInCat = series.sortedBy { it.name.lowercase() }
                            aplicarFiltroPesquisa()
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            })
        }
    }

    private fun carregarRecentesSeries() {
        if (allSeriesCache.isNotEmpty()) {
            val recentes = allSeriesCache.sortedWith(
                compareByDescending<SeriesItem> {
                    maxOf(
                        parseTimestamp(it.lastModified),
                        parseTimestamp(it.added)
                    )
                }.thenByDescending { it.seriesId }
            ).take(100)
            allSeriesInCat = recentes
            aplicarFiltroPesquisa()
        } else {
            carregarContadoresSeries()
        }
    }

    private fun carregarFavoritosSeries() {
        val favPrefs = getSharedPreferences("series_fav_prefs", Context.MODE_PRIVATE)
        val favIds = favPrefs.getStringSet("fav_ids", emptySet()) ?: emptySet()

        if (favIds.isEmpty()) {
            allSeriesInCat = emptyList()
            aplicarFiltroPesquisa()
            Toast.makeText(this, "Nenhuma série nos favoritos", Toast.LENGTH_SHORT).show()
            return
        }

        val seriesFavoritas = allSeriesCache.filter { favIds.contains(it.seriesId.toString()) }

        if (seriesFavoritas.isNotEmpty()) {
            allSeriesInCat = seriesFavoritas
            aplicarFiltroPesquisa()
        } else {
            // Se ainda não estiver em cache, vai buscar a lista geral da API
            val url = "$baseUrl/player_api.php?username=$user&password=$pass&action=get_series"
            val req = Request.Builder().url(url).header("User-Agent", IptvServiceConfig.getUserAgent(this@SeriesActivity)).build()

            client.newCall(req).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {}

                override fun onResponse(call: Call, response: Response) {
                    val json = response.body?.string() ?: return
                    try {
                        val type = object : TypeToken<List<SeriesItem>>() {}.type
                        val todasSeries: List<SeriesItem> = gson.fromJson(json, type)

                        runOnUiThread {
                            allSeriesCache.clear()
                            allSeriesCache.addAll(todasSeries)
                            allSeriesInCat = todasSeries.filter { favIds.contains(it.seriesId.toString()) }
                            aplicarFiltroPesquisa()
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            })
        }
    }

    private fun carregarSeriesDaCategoria(catId: String) {
        val url = "$baseUrl/player_api.php?username=$user&password=$pass&action=get_series&category_id=$catId"
        val req = Request.Builder().url(url).header("User-Agent", IptvServiceConfig.getUserAgent(this@SeriesActivity)).build()

        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {}

            override fun onResponse(call: Call, response: Response) {
                val json = response.body?.string() ?: return
                try {
                    val type = object : TypeToken<List<SeriesItem>>() {}.type
                    val series: List<SeriesItem> = gson.fromJson(json, type)

                    runOnUiThread {
                        allSeriesInCat = series
                        CategoryCountHelper.saveSeriesCounts(this@SeriesActivity, mapOf(catId to series.size))
                        (rvCategories.adapter as? SeriesCategoryAdapter)?.atualizarTextoVisivel(catId)
                        series.forEach { s ->
                            if (allSeriesCache.none { it.seriesId == s.seriesId }) {
                                allSeriesCache.add(s)
                            }
                        }
                        aplicarFiltroPesquisa()
                    }
                } catch (e: Exception) {
                    // Ignora parsing vazio
                }
            }
        })
    }

    private fun aplicarFiltroPesquisa() {
        val q = etSearch.text?.toString()?.trim()?.lowercase() ?: ""
        val lista = if (q.isEmpty()) {
            allSeriesInCat
        } else {
            allSeriesInCat.filter { it.name.lowercase().contains(q) }
        }

        if (seriesAdapter == null) {
            seriesAdapter = SeriesGridAdapter(lista,
                onClick = { item -> abrirDetalhesSerie(item) },
                onLongClick = { item -> alternarFavoritoSerie(item) }
            )
            rvSeries.adapter = seriesAdapter
        } else {
            seriesAdapter?.atualizar(lista)
        }

        if (lastClickedSeriesId != -1) {
            focarUltimaSerie()
        } else {
            (rvSeries.layoutManager as? GridLayoutManager)?.scrollToPositionWithOffset(0, 0)
            rvSeries.scrollToPosition(0)
        }
    }

    private fun alternarFavoritoSerie(serie: SeriesItem) {
        val favPrefs = getSharedPreferences("series_fav_prefs", Context.MODE_PRIVATE)
        val setAtual = favPrefs.getStringSet("fav_ids", emptySet())?.toMutableSet() ?: mutableSetOf()
        val idStr = serie.seriesId.toString()

        if (setAtual.contains(idStr)) {
            setAtual.remove(idStr)
            Toast.makeText(this, "${serie.name} removida dos favoritos", Toast.LENGTH_SHORT).show()
        } else {
            setAtual.add(idStr)
            Toast.makeText(this, "${serie.name} adicionada aos favoritos!", Toast.LENGTH_SHORT).show()
        }

        favPrefs.edit().putStringSet("fav_ids", setAtual).apply()

        if (currentCategoryId == "FAVORITES") {
            carregarFavoritosSeries()
        } else {
            seriesAdapter?.notifyDataSetChanged()
        }
    }

    private fun abrirDetalhesSerie(serie: SeriesItem) {
        val catName = categoriasCache.firstOrNull { it.categoryId == serie.categoryId }?.categoryName
        val isAdult = ParentalControlManager.isAdultCategory(catName) || ParentalControlManager.isAdultCategory(serie.name)
        val catId = serie.categoryId.orEmpty().ifBlank { "SERIES_${serie.seriesId}" }
        if (ParentalControlManager.isParentalControlEnabled(this) &&
            isAdult &&
            !ParentalControlManager.isCategoryUnlocked(catId)
        ) {
            ParentalControlManager.promptPin(
                activity = this,
                categoryName = serie.name ?: "Série Adulta",
                onCorrect = {
                    ParentalControlManager.unlockCategory(catId)
                    abrirDetalhesSerie(serie)
                }
            )
            return
        }

        lastClickedSeriesId = serie.seriesId
        val intent = Intent(this, SeriesDetailActivity::class.java).apply {
            putExtra("SERIES_ID", serie.seriesId)
            putExtra("SERIES_NAME", serie.name)
            putExtra("SERIES_COVER", serie.cover)
            putExtra("SERIES_PLOT", serie.plot)
        }
        startActivity(intent)
    }

    // Adaptador Categorias
    inner class SeriesCategoryAdapter(
        private val list: List<SeriesCategory>,
        private var selectedPosition: Int,
        private val onClick: (SeriesCategory) -> Unit
    ) : RecyclerView.Adapter<SeriesCategoryAdapter.ViewHolder>() {

        fun posicaoSelecionada(): Int = selectedPosition

        fun selecionarPorId(categoryId: String) {
            val idx = list.indexOfFirst { it.categoryId == categoryId }
            if (idx >= 0 && idx != selectedPosition) {
                val prev = selectedPosition
                selectedPosition = idx
                if (prev != RecyclerView.NO_POSITION) notifyItemChanged(prev)
                notifyItemChanged(idx)
            }
        }

        fun atualizarTextoVisivel(categoryId: String) {
            val position = list.indexOfFirst { it.categoryId == categoryId }
            if (position < 0) return
            val holder = rvCategories.findViewHolderForAdapterPosition(position) as? ViewHolder ?: return
            holder.tv.text = textoCategoria(list[position])
        }

        fun atualizarTextosVisiveis() {
            for (position in 0 until itemCount) {
                val holder = rvCategories.findViewHolderForAdapterPosition(position) as? ViewHolder ?: continue
                holder.tv.text = textoCategoria(list[position])
            }
        }

        private fun textoCategoria(cat: SeriesCategory): String {
            val count = when (cat.categoryId) {
                "FAVORITES" -> {
                    val favPrefs = rvCategories.context.getSharedPreferences("series_fav_prefs", Context.MODE_PRIVATE)
                    favPrefs.getStringSet("fav_ids", emptySet())?.size ?: 0
                }
                "RECENT" -> {
                    if (allSeriesCache.isNotEmpty()) minOf(100, allSeriesCache.size)
                    else CategoryCountHelper.getSeriesCount(rvCategories.context, "RECENT")
                }
                else -> CategoryCountHelper.getSeriesCount(rvCategories.context, cat.categoryId)
            }
            return if (count > 0) "${cat.categoryName} ($count)" else cat.categoryName
        }

        inner class ViewHolder(v: View) : RecyclerView.ViewHolder(v) {
            val tv: TextView = v.findViewById(R.id.tvCategoryTitle)

            fun atualizarDestaque(hasFocus: Boolean = itemView.hasFocus()) {
                val currentSelected = bindingAdapterPosition == selectedPosition
                val ctx = itemView.context
                val isPereira = AppThemeColors.isPereiraTheme(ctx)
                val radius = dp(if (isPereira) 18 else 8).toFloat()
                tv.background = GradientDrawable().apply {
                    if (hasFocus) {
                        setColor(AppThemeColors.mapColor(ctx, 0xFF2A4365.toInt()))
                        setStroke(dp(2), AppThemeColors.mapColor(ctx, 0xFF42D6E8.toInt()))
                        cornerRadius = radius
                    } else if (currentSelected) {
                        setColor(AppThemeColors.mapColor(ctx, 0xFF23324A.toInt()))
                        if (isPereira) setStroke(dp(1), 0x6638BDF8)
                        cornerRadius = radius
                    } else {
                        setColor(0x00000000)
                    }
                }
                if (hasFocus) {
                    itemView.animate().scaleX(1.04f).scaleY(1.04f).setDuration(120).start()
                    itemView.elevation = dp(4).toFloat()
                } else {
                    itemView.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120).start()
                    itemView.elevation = 0f
                }
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_category, parent, false)
            return ViewHolder(v)
        }

        override fun getItemCount() = list.size

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val cat = list[position]
            holder.tv.text = textoCategoria(cat)

            if (cat.categoryId == "FAVORITES" || cat.categoryId == "RECENT") {
                holder.tv.setTextColor(AppThemeColors.mapColor(holder.itemView.context, 0xFFF5C56B.toInt()))
            } else {
                holder.tv.setTextColor(0xFFFFFFFF.toInt())
            }

            holder.atualizarDestaque()

            holder.itemView.onFocusChangeListener = View.OnFocusChangeListener { _, hasFocus ->
                holder.atualizarDestaque(hasFocus)
            }

            holder.itemView.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    return@setOnKeyListener true
                }
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                    val currentPos = holder.bindingAdapterPosition
                    if (currentPos == 0) {
                        findViewById<ImageButton>(R.id.btnBackSeries)?.requestFocus()
                        return@setOnKeyListener true
                    }
                }
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    val currentPos = holder.bindingAdapterPosition
                    if (currentPos != RecyclerView.NO_POSITION && currentPos >= list.size - 1) {
                        return@setOnKeyListener true
                    }
                }
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    val targetPos = if (lastClickedSeriesId != -1) {
                        val p = seriesAdapter?.getLista()?.indexOfFirst { it.seriesId == lastClickedSeriesId } ?: 0
                        if (p >= 0) p else 0
                    } else 0
                    rvSeries.post {
                        (rvSeries.layoutManager as? GridLayoutManager)?.scrollToPositionWithOffset(targetPos, 0)
                        rvSeries.postDelayed({
                            rvSeries.findViewHolderForAdapterPosition(targetPos)?.itemView?.requestFocus()
                        }, 60)
                    }
                    return@setOnKeyListener true
                }
                false
            }

            holder.itemView.setOnClickListener {
                val clickedPos = holder.bindingAdapterPosition
                if (clickedPos == RecyclerView.NO_POSITION) return@setOnClickListener
                val prev = selectedPosition
                selectedPosition = clickedPos
                if (prev != RecyclerView.NO_POSITION && prev != clickedPos) {
                    (rvCategories.findViewHolderForAdapterPosition(prev) as? ViewHolder)?.atualizarDestaque()
                }
                holder.atualizarDestaque(true)
                onClick(cat)
            }
        }
    }

    // Adaptador Grelha de Séries
    inner class SeriesGridAdapter(
        private var list: List<SeriesItem>,
        private val onClick: (SeriesItem) -> Unit,
        private val onLongClick: (SeriesItem) -> Unit
    ) : RecyclerView.Adapter<SeriesGridAdapter.ViewHolder>() {

        fun getLista(): List<SeriesItem> = list

        fun atualizar(novaLista: List<SeriesItem>) {
            list = novaLista
            notifyDataSetChanged()
        }

        inner class ViewHolder(v: View) : RecyclerView.ViewHolder(v) {
            val ivCover: ImageView = v.findViewById(R.id.ivSeriesCover)
            val tvTitle: TextView = v.findViewById(R.id.tvSeriesTitle)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_series, parent, false)
            return ViewHolder(v)
        }

        override fun getItemCount() = list.size

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val s = list[position]
            holder.tvTitle.text = s.name

            if (!s.cover.isNullOrEmpty()) {
                Glide.with(holder.itemView.context)
                    .load(s.cover)
                    .override(280, 420)
                    .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.AUTOMATIC)
                    .centerCrop()
                    .into(holder.ivCover)
            } else {
                holder.ivCover.setImageResource(R.mipmap.ic_launcher)
            }

            holder.itemView.setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    v.animate().scaleX(1.07f).scaleY(1.07f).setDuration(140).start()
                    (v as? androidx.cardview.widget.CardView)?.cardElevation = dp(12).toFloat()
                } else {
                    v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(140).start()
                    (v as? androidx.cardview.widget.CardView)?.cardElevation = dp(4).toFloat()
                }
            }

            holder.itemView.setOnClickListener { onClick(s) }

            holder.itemView.setOnLongClickListener {
                onLongClick(s)
                true
            }
        }
    }
}
