package com.example.myapplication

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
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

class MoviesActivity : BaseActivity() {

    private val BASE_URL: String get() = IptvServiceConfig.baseUrl(this)
    private val client = OkHttpClient()
    private val gson = Gson()

    private lateinit var rvCategories: RecyclerView
    private lateinit var rvMovies: RecyclerView
    private lateinit var etSearch: EditText
    private lateinit var btnSortOrder: Button

    private var allMoviesInCat = listOf<VodStream>()
    private val allMoviesCache = mutableListOf<VodStream>() // Cache geral para Favoritos e Histórico
    private var movieFavIdsCache: Set<String> = emptySet()
    private var isFetchingAllMovies = false
    private var movieAdapter: MovieGridAdapter? = null
    private var lastClickedMovieId: Int = -1

    private fun carregarCacheDiscoSeExistir() {
        if (allMoviesCache.isNotEmpty()) return
        try {
            val cacheFile = java.io.File(cacheDir, "vod_movies_cache.json")
            if (cacheFile.exists() && cacheFile.length() > 0) {
                val type = object : TypeToken<List<VodStream>>() {}.type
                val filmes: List<VodStream>? = java.io.FileReader(cacheFile).use { reader ->
                    gson.fromJson(reader, type)
                }
                if (!filmes.isNullOrEmpty()) {
                    allMoviesCache.clear()
                    allMoviesCache.addAll(filmes)
                }
            }
        } catch (_: Exception) {}
    }

    private var currentCategoryId = ""
    private var categoriasCache: List<VodCategory> = emptyList()
    private var user = ""
    private var pass = ""

    // 0 = Padrão, 1 = Nome (A-Z), 2 = Mais Recentes, 3 = Melhor Avaliação
    private var currentSortMode = 0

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
        setContentView(R.layout.activity_movies)

        // Botão para sair da atividade e regressar ao menu principal (com foco limpo)
        findViewById<ImageButton>(R.id.btnBackMovies)?.apply {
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
                                btnSortOrder.requestFocus()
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

        rvCategories = findViewById(R.id.rvMovieCategories)
        rvMovies = findViewById(R.id.rvMoviesGrid)
        etSearch = findViewById(R.id.etSearchMovie)
        btnSortOrder = findViewById(R.id.btnSortOrder)

        rvCategories.itemAnimator = null
        rvMovies.itemAnimator = null
        rvCategories.setHasFixedSize(true)
        rvMovies.setHasFixedSize(true)

        rvCategories.layoutManager = LinearLayoutManager(this)
        rvMovies.layoutManager = GridLayoutManager(this, if (AppThemeColors.isPereiraTheme(this)) 6 else 5)

        carregarCacheDiscoSeExistir()
        carregarCategoriasFilmes()

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                lastClickedMovieId = -1
                aplicarFiltroEOrdenacao()
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        btnSortOrder.setOnClickListener {
            abrirDialogoOrdenacao()
        }
        btnSortOrder.foreground = null
        btnSortOrder.outlineProvider = null
        btnSortOrder.elevation = 0f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            btnSortOrder.defaultFocusHighlightEnabled = false
        }
        btnSortOrder.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                v.animate().scaleX(1.06f).scaleY(1.06f).setDuration(120).start()
            } else {
                v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120).start()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val favPrefs = getSharedPreferences("movie_fav_prefs", Context.MODE_PRIVATE)
        movieFavIdsCache = favPrefs.getStringSet("fav_ids", emptySet()) ?: emptySet()
        // Atualiza a vista ao regressar da reprodução ou dos detalhes
        when (currentCategoryId) {
            "ALL_MOVIES" -> carregarTodosFilmes()
            "FAVORITES" -> carregarFavoritos()
            "RESUME" -> carregarContinuarAVer()
            "RECENT" -> carregarRecentes()
            else -> {
                movieAdapter?.notifyDataSetChanged()
                focarUltimoFilme()
            }
        }
    }

    private fun carregarCategoriasFilmes() {
        val url = "$BASE_URL/player_api.php?username=$user&password=$pass&action=get_vod_categories"
        val req = Request.Builder().url(url).header("User-Agent", IptvServiceConfig.getUserAgent(this@MoviesActivity)).build()

        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                runOnUiThread { Toast.makeText(this@MoviesActivity, "Erro ao carregar categorias", Toast.LENGTH_SHORT).show() }
            }

            override fun onResponse(call: Call, response: Response) {
                val json = response.body?.string() ?: return
                try {
                    val type = object : TypeToken<List<VodCategory>>() {}.type
                    val categoriasRemotas: List<VodCategory> = gson.fromJson(json, type)

                    val categoriasCompletas = mutableListOf<VodCategory>()
                    categoriasCompletas.add(VodCategory("RECENT", getString(R.string.category_recent), 0))
                    categoriasCompletas.add(VodCategory("FAVORITES", getString(R.string.category_favorites), 0))
                    categoriasCompletas.add(VodCategory("RESUME", "▶ CONTINUAR A VER", 0))
                    categoriasCompletas.add(VodCategory("ALL_MOVIES", "🌟 TODOS OS FILMES", 0))
                    categoriasCompletas.addAll(categoriasRemotas)
                    categoriasCache = categoriasCompletas

                    runOnUiThread {
                        val initialPos = 0
                        rvCategories.adapter = MovieCategoryAdapter(categoriasCompletas, initialPos) { cat ->
                            if (ParentalControlManager.isParentalControlEnabled(this@MoviesActivity) &&
                                ParentalControlManager.isAdultCategory(cat.categoryName) &&
                                !ParentalControlManager.isCategoryUnlocked(cat.categoryId)
                            ) {
                                ParentalControlManager.promptPin(
                                    activity = this@MoviesActivity,
                                    categoryName = cat.categoryName,
                                    onCorrect = {
                                        ParentalControlManager.unlockCategory(cat.categoryId)
                                        (rvCategories.adapter as? MovieCategoryAdapter)?.selecionarPorId(cat.categoryId)
                                        tratarSelecaoCategoria(cat.categoryId)
                                    },
                                    onCancel = {
                                        (rvCategories.adapter as? MovieCategoryAdapter)?.selecionarPorId(currentCategoryId)
                                    }
                                )
                                return@MovieCategoryAdapter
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
                        carregarContadoresFilmes()
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        Toast.makeText(this@MoviesActivity, "Erro no formato de categorias", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        })
    }

    private fun carregarContadoresFilmes() {
        if (isFetchingAllMovies) return
        isFetchingAllMovies = true
        val url = "$BASE_URL/player_api.php?username=$user&password=$pass&action=get_vod_streams"
        val req = Request.Builder().url(url).header("User-Agent", IptvServiceConfig.getUserAgent(this@MoviesActivity)).build()
        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                isFetchingAllMovies = false
            }
            override fun onResponse(call: Call, response: Response) {
                isFetchingAllMovies = false
                val json = response.body?.string() ?: return
                try {
                    val type = object : TypeToken<List<VodStream>>() {}.type
                    val filmes: List<VodStream> = gson.fromJson(json, type)
                    allMoviesCache.clear()
                    allMoviesCache.addAll(filmes)
                    try {
                        java.io.File(cacheDir, "vod_movies_cache.json").writeText(json)
                    } catch (_: Exception) {}
                    val counts = filmes.mapNotNull { it.categoryId }.groupingBy { it }.eachCount().toMutableMap()
                    counts["ALL_MOVIES"] = filmes.size
                    counts["RECENT"] = minOf(100, filmes.size)
                    CategoryCountHelper.saveVodCounts(this@MoviesActivity, counts)
                    runOnUiThread {
                        (rvCategories.adapter as? MovieCategoryAdapter)?.atualizarTextosVisiveis()
                        if (currentCategoryId == "ALL_MOVIES") {
                            carregarTodosFilmes()
                        } else if (currentCategoryId == "RECENT") {
                            carregarRecentes()
                        }
                    }
                } catch (_: Exception) {}
            }
        })
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT &&
            rvMovies.hasFocus()) {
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
        val categoryAdapter = rvCategories.adapter as? MovieCategoryAdapter ?: return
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

    private fun focarUltimoFilme() {
        val targetId = lastClickedMovieId
        if (targetId == -1) return
        val adapter = movieAdapter ?: return
        val pos = adapter.getLista().indexOfFirst { it.streamId == targetId }
        if (pos >= 0) {
            rvMovies.post {
                rvMovies.scrollToPosition(pos)
                rvMovies.postDelayed({
                    val vh = rvMovies.findViewHolderForAdapterPosition(pos)
                    if (vh != null) {
                        vh.itemView.requestFocus()
                    } else {
                        rvMovies.scrollToPosition(pos)
                        rvMovies.postDelayed({
                            rvMovies.findViewHolderForAdapterPosition(pos)?.itemView?.requestFocus()
                        }, 80)
                    }
                }, 80)
            }
        }
    }

    private fun tratarSelecaoCategoria(catId: String) {
        lastClickedMovieId = -1
        currentCategoryId = catId
        (rvMovies.layoutManager as? GridLayoutManager)?.scrollToPositionWithOffset(0, 0)
        rvMovies.scrollToPosition(0)
        val isAll = (catId == "ALL_MOVIES")
        val searchParent = etSearch.parent as? View
        searchParent?.visibility = if (isAll) View.VISIBLE else View.GONE

        when (catId) {
            "ALL_MOVIES" -> carregarTodosFilmes()
            "FAVORITES" -> carregarFavoritos()
            "RESUME" -> carregarContinuarAVer()
            "RECENT" -> carregarRecentes()
            else -> carregarFilmesDaCategoria(catId)
        }
        focarPastaSelecionada()
    }

    private fun carregarTodosFilmes() {
        if (allMoviesCache.isNotEmpty()) {
            allMoviesInCat = allMoviesCache.sortedBy { it.name.lowercase() }
            aplicarFiltroEOrdenacao()
        } else {
            val url = "$BASE_URL/player_api.php?username=$user&password=$pass&action=get_vod_streams"
            val req = Request.Builder().url(url).header("User-Agent", IptvServiceConfig.getUserAgent(this@MoviesActivity)).build()
            client.newCall(req).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    runOnUiThread {
                        Toast.makeText(this@MoviesActivity, "Erro ao carregar filmes", Toast.LENGTH_SHORT).show()
                    }
                }
                override fun onResponse(call: Call, response: Response) {
                    val json = response.body?.string() ?: return
                    try {
                        val type = object : TypeToken<List<VodStream>>() {}.type
                        val filmes: List<VodStream> = gson.fromJson(json, type)
                        runOnUiThread {
                            allMoviesCache.clear()
                            allMoviesCache.addAll(filmes)
                            val counts = filmes.mapNotNull { it.categoryId }.groupingBy { it }.eachCount().toMutableMap()
                            counts["ALL_MOVIES"] = filmes.size
                            counts["RECENT"] = minOf(40, filmes.size)
                            CategoryCountHelper.saveVodCounts(this@MoviesActivity, counts)
                            (rvCategories.adapter as? MovieCategoryAdapter)?.atualizarTextosVisiveis()

                            allMoviesInCat = filmes.sortedBy { it.name.lowercase() }
                            aplicarFiltroEOrdenacao()
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            })
        }
    }

    private fun carregarRecentes() {
        if (allMoviesCache.isNotEmpty()) {
            val filmesOrdenados = allMoviesCache.sortedWith(
                compareByDescending<VodStream> { parseTimestamp(it.added) }
                    .thenByDescending { it.streamId }
            ).take(100)
            allMoviesInCat = filmesOrdenados
            aplicarFiltroEOrdenacao()
        } else {
            carregarContadoresFilmes()
        }
    }

    private fun carregarFavoritos() {
        val favPrefs = getSharedPreferences("movie_fav_prefs", Context.MODE_PRIVATE)
        val favIds = favPrefs.getStringSet("fav_ids", emptySet()) ?: emptySet()

        if (favIds.isEmpty()) {
            allMoviesInCat = emptyList()
            aplicarFiltroEOrdenacao()
            Toast.makeText(this, "Nenhum filme nos favoritos", Toast.LENGTH_SHORT).show()
            return
        }

        val filmesFavoritos = allMoviesCache.filter { favIds.contains(it.streamId.toString()) }

        if (filmesFavoritos.isNotEmpty()) {
            allMoviesInCat = filmesFavoritos
            aplicarFiltroEOrdenacao()
        } else {
            // Busca o catálogo geral para preencher a cache caso o utilizador entre logo em favoritos
            val url = "$BASE_URL/player_api.php?username=$user&password=$pass&action=get_vod_streams"
            val req = Request.Builder().url(url).header("User-Agent", IptvServiceConfig.getUserAgent(this@MoviesActivity)).build()

            client.newCall(req).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {}

                override fun onResponse(call: Call, response: Response) {
                    val json = response.body?.string() ?: return
                    try {
                        val type = object : TypeToken<List<VodStream>>() {}.type
                        val todosFilmes: List<VodStream> = gson.fromJson(json, type)

                        runOnUiThread {
                            allMoviesCache.clear()
                            allMoviesCache.addAll(todosFilmes)
                            allMoviesInCat = todosFilmes.filter { favIds.contains(it.streamId.toString()) }
                            aplicarFiltroEOrdenacao()
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            })
        }
    }

    private fun carregarContinuarAVer() {
        val resumePrefs = getSharedPreferences("vod_resume_prefs", Context.MODE_PRIVATE)
        val todosOsRegistos = resumePrefs.all

        val idsComProgresso = todosOsRegistos.keys
            .filter { it.startsWith("pos_") && (todosOsRegistos[it] as? Long ?: 0L) > 10000L }
            .map { it.removePrefix("pos_") }
            .toSet()

        if (idsComProgresso.isEmpty()) {
            allMoviesInCat = emptyList()
            aplicarFiltroEOrdenacao()
            Toast.makeText(this, "Nenhum filme em progresso", Toast.LENGTH_SHORT).show()
            return
        }

        val filmesEmProgresso = allMoviesCache.filter { idsComProgresso.contains(it.streamId.toString()) }

        if (filmesEmProgresso.isNotEmpty()) {
            allMoviesInCat = filmesEmProgresso
            aplicarFiltroEOrdenacao()
        } else {
            val url = "$BASE_URL/player_api.php?username=$user&password=$pass&action=get_vod_streams"
            val req = Request.Builder().url(url).header("User-Agent", IptvServiceConfig.getUserAgent(this@MoviesActivity)).build()

            client.newCall(req).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {}

                override fun onResponse(call: Call, response: Response) {
                    val json = response.body?.string() ?: return
                    try {
                        val type = object : TypeToken<List<VodStream>>() {}.type
                        val todosFilmes: List<VodStream> = gson.fromJson(json, type)

                        runOnUiThread {
                            allMoviesCache.clear()
                            allMoviesCache.addAll(todosFilmes)
                            allMoviesInCat = todosFilmes.filter { idsComProgresso.contains(it.streamId.toString()) }
                            aplicarFiltroEOrdenacao()
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            })
        }
    }

    private fun carregarFilmesDaCategoria(catId: String) {
        val url = "$BASE_URL/player_api.php?username=$user&password=$pass&action=get_vod_streams&category_id=$catId"
        val req = Request.Builder().url(url).header("User-Agent", IptvServiceConfig.getUserAgent(this@MoviesActivity)).build()

        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {}

            override fun onResponse(call: Call, response: Response) {
                val json = response.body?.string() ?: return
                try {
                    val type = object : TypeToken<List<VodStream>>() {}.type
                    val filmes: List<VodStream> = gson.fromJson(json, type)

                    runOnUiThread {
                        allMoviesInCat = filmes
                        CategoryCountHelper.saveVodCounts(this@MoviesActivity, mapOf(catId to filmes.size))
                        (rvCategories.adapter as? MovieCategoryAdapter)?.atualizarTextoVisivel(catId)
                        filmes.forEach { f ->
                            if (allMoviesCache.none { it.streamId == f.streamId }) {
                                allMoviesCache.add(f)
                            }
                        }
                        aplicarFiltroEOrdenacao()
                    }
                } catch (e: Exception) {
                    // Ignora parsing vazio
                }
            }
        })
    }

    private fun aplicarFiltroEOrdenacao() {
        val query = etSearch.text.toString().lowercase().trim()
        var lista = if (query.isEmpty()) {
            allMoviesInCat
        } else {
            allMoviesInCat.filter { it.name.lowercase().contains(query) }
        }

        lista = when (currentSortMode) {
            1 -> lista.sortedBy { it.name.lowercase() }
            2 -> lista.sortedWith(
                compareByDescending<VodStream> { parseTimestamp(it.added) }
                    .thenByDescending { it.streamId }
            )
            3 -> lista.sortedByDescending { it.rating_5based ?: it.rating?.toDoubleOrNull() ?: 0.0 }
            else -> lista
        }

        if (movieAdapter == null) {
            movieAdapter = MovieGridAdapter(
                lista,
                onClick = { filme -> abrirFilme(filme) },
                onLongClick = { filme -> alternarFavorito(filme) }
            )
            rvMovies.adapter = movieAdapter
        } else {
            movieAdapter?.atualizar(lista)
        }

        if (lastClickedMovieId != -1) {
            focarUltimoFilme()
        } else {
            (rvMovies.layoutManager as? GridLayoutManager)?.scrollToPositionWithOffset(0, 0)
            rvMovies.scrollToPosition(0)
        }
    }

    private fun abrirDialogoOrdenacao() {
        val opcoes = arrayOf(
            getString(R.string.sort_default).replace(Regex("^[^:]+:\\s*"), ""),
            getString(R.string.sort_name),
            getString(R.string.sort_recent),
            getString(R.string.sort_rating)
        )
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(getString(R.string.sort_dialog_title))
            .setSingleChoiceItems(opcoes, currentSortMode) { dialog, which ->
                currentSortMode = which
                btnSortOrder.text = getString(R.string.sort_prefix, opcoes[which])
                aplicarFiltroEOrdenacao()
                dialog.dismiss()
            }
            .show()
    }

    private fun alternarFavorito(filme: VodStream) {
        val favPrefs = getSharedPreferences("movie_fav_prefs", Context.MODE_PRIVATE)
        val setAtual = favPrefs.getStringSet("fav_ids", emptySet())?.toMutableSet() ?: mutableSetOf()
        val idStr = filme.streamId.toString()

        if (setAtual.contains(idStr)) {
            setAtual.remove(idStr)
            Toast.makeText(this, "${filme.name} removido dos favoritos", Toast.LENGTH_SHORT).show()
        } else {
            setAtual.add(idStr)
            Toast.makeText(this, "${filme.name} adicionado aos favoritos!", Toast.LENGTH_SHORT).show()
        }

        favPrefs.edit().putStringSet("fav_ids", setAtual).apply()
        movieFavIdsCache = setAtual

        if (currentCategoryId == "FAVORITES") {
            carregarFavoritos()
        } else {
            movieAdapter?.notifyDataSetChanged()
        }
    }

    private fun abrirFilme(filme: VodStream) {
        val catName = categoriasCache.firstOrNull { it.categoryId == filme.categoryId }?.categoryName
        val isAdult = ParentalControlManager.isAdultCategory(catName) || ParentalControlManager.isAdultCategory(filme.name)
        val catId = filme.categoryId.orEmpty().ifBlank { "VOD_${filme.streamId}" }
        if (ParentalControlManager.isParentalControlEnabled(this) &&
            isAdult &&
            !ParentalControlManager.isCategoryUnlocked(catId)
        ) {
            ParentalControlManager.promptPin(
                activity = this,
                categoryName = filme.name ?: "Filme Adulto",
                onCorrect = {
                    ParentalControlManager.unlockCategory(catId)
                    abrirFilme(filme)
                }
            )
            return
        }

        lastClickedMovieId = filme.streamId
        val intent = Intent(this, MovieDetailActivity::class.java).apply {
            putExtra("STREAM_ID", filme.streamId)
            putExtra("STREAM_TITLE", filme.name)
            putExtra("STREAM_ICON", filme.streamIcon)
            putExtra("CONTAINER_EXT", filme.containerExtension ?: "mp4")
        }
        startActivity(intent)
    }

    // --- ADAPTER CATEGORIAS VOD ---
    inner class MovieCategoryAdapter(
        private val list: List<VodCategory>,
        private var selectedPosition: Int,
        private val onClick: (VodCategory) -> Unit
    ) : RecyclerView.Adapter<MovieCategoryAdapter.ViewHolder>() {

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

        private fun textoCategoria(cat: VodCategory): String {
            val count = when (cat.categoryId) {
                "FAVORITES" -> {
                    val favPrefs = rvCategories.context.getSharedPreferences("movie_fav_prefs", Context.MODE_PRIVATE)
                    favPrefs.getStringSet("fav_ids", emptySet())?.size ?: 0
                }
                "RESUME" -> {
                    val resumePrefs = rvCategories.context.getSharedPreferences("vod_resume_prefs", Context.MODE_PRIVATE)
                    resumePrefs.all.keys.count { it.startsWith("pos_") && (resumePrefs.all[it] as? Long ?: 0L) > 10000L }
                }
                "RECENT" -> {
                    if (allMoviesCache.isNotEmpty()) minOf(40, allMoviesCache.size)
                    else CategoryCountHelper.getVodCount(rvCategories.context, "RECENT")
                }
                else -> CategoryCountHelper.getVodCount(rvCategories.context, cat.categoryId)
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

            if (cat.categoryId == "FAVORITES" || cat.categoryId == "RESUME" || cat.categoryId == "RECENT") {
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
                        findViewById<ImageButton>(R.id.btnBackMovies)?.requestFocus()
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
                    val targetPos = if (lastClickedMovieId != -1) {
                        val p = movieAdapter?.getLista()?.indexOfFirst { it.streamId == lastClickedMovieId } ?: 0
                        if (p >= 0) p else 0
                    } else 0
                    rvMovies.post {
                        (rvMovies.layoutManager as? GridLayoutManager)?.scrollToPositionWithOffset(targetPos, 0)
                        rvMovies.postDelayed({
                            rvMovies.findViewHolderForAdapterPosition(targetPos)?.itemView?.requestFocus()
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

    // --- ADAPTER GRELHA DE POSTERS ---
    inner class MovieGridAdapter(
        private var list: List<VodStream>,
        private val onClick: (VodStream) -> Unit,
        private val onLongClick: (VodStream) -> Unit
    ) : RecyclerView.Adapter<MovieGridAdapter.ViewHolder>() {

        fun getLista(): List<VodStream> = list

        fun atualizar(novaLista: List<VodStream>) {
            list = novaLista
            notifyDataSetChanged()
        }

        inner class ViewHolder(v: View) : RecyclerView.ViewHolder(v) {
            val ivPoster: ImageView = v.findViewById(R.id.ivMoviePoster)
            val tvTitle: TextView = v.findViewById(R.id.tvMovieTitle)
            val ivFavStar: ImageView = v.findViewById(R.id.ivFavStar)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_movie, parent, false)
            return ViewHolder(v)
        }

        override fun getItemCount() = list.size

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val movie = list[position]
            holder.tvTitle.text = movie.name

            val isFav = movieFavIdsCache.contains(movie.streamId.toString())

            holder.ivFavStar.visibility = if (isFav) View.VISIBLE else View.GONE
            holder.ivFavStar.setImageResource(if (isFav) android.R.drawable.btn_star_big_on else android.R.drawable.btn_star_big_off)

            if (!movie.streamIcon.isNullOrEmpty()) {
                Glide.with(holder.itemView.context)
                    .load(movie.streamIcon)
                    .override(280, 420)
                    .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.AUTOMATIC)
                    .centerCrop()
                    .into(holder.ivPoster)
            } else {
                holder.ivPoster.setImageResource(R.mipmap.ic_launcher)
            }

            holder.itemView.setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    v.animate().scaleX(1.07f).scaleY(1.07f).setDuration(140).start()
                    (v as? androidx.cardview.widget.CardView)?.cardElevation = dp(12).toFloat()
                } else {
                    v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(140).start()
                    (v as? androidx.cardview.widget.CardView)?.cardElevation = dp(2).toFloat()
                }
            }

            holder.itemView.setOnClickListener { onClick(movie) }

            holder.itemView.setOnLongClickListener {
                onLongClick(movie)
                true
            }
        }
    }
}
