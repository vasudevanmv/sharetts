package com.vasudevanmv.sharetts

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.lifecycle.lifecycleScope
import com.vasudevanmv.sharetts.databinding.ActivityMainBinding
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity(), TTSStateListener {

    private lateinit var binding: ActivityMainBinding
    private var ttsService: TTSService? = null
    private var bound = false
    private val adapter = ParagraphAdapter { index -> ttsService?.seekTo(index) }
    private var suppressSeekCallback = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            ttsService = (binder as TTSService.LocalBinder).getService()
            ttsService?.listener = this@MainActivity
            bound = true
            val (title, index, total) = ttsService!!.getSnapshot()
            if (total > 0) {
                adapter.submit(ttsService!!.getParagraphs())
                onStateChanged(title, index, total, ttsService!!.isCurrentlyPlaying())
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            bound = false
            ttsService = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.paragraphList.layoutManager = LinearLayoutManager(this)
        binding.paragraphList.adapter = adapter

        binding.playPauseButton.setOnClickListener {
            sendServiceAction(TTSService.ACTION_PLAY_PAUSE)
        }
        binding.nextButton.setOnClickListener {
            sendServiceAction(TTSService.ACTION_NEXT)
        }
        binding.prevButton.setOnClickListener {
            sendServiceAction(TTSService.ACTION_PREV)
        }
        binding.progressBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {}
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                if (!suppressSeekCallback) {
                    ttsService?.seekTo(seekBar?.progress ?: 0)
                }
            }
        })

        requestNotificationPermissionIfNeeded()
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        val url = extractUrl(sharedText)
        if (url == null) {
            Toast.makeText(this, "No link found in shared text", Toast.LENGTH_SHORT).show()
            return
        }
        loadArticle(url)
    }

    private fun loadArticle(url: String) {
        binding.titleText.text = getString(R.string.fetching)
        lifecycleScope.launch {
            try {
                val article = ArticleExtractor.fetch(url)
                adapter.submit(article.paragraphs)
                binding.titleText.text = article.title

                val loadIntent = Intent(this@MainActivity, TTSService::class.java).apply {
                    action = TTSService.ACTION_LOAD
                    putExtra(TTSService.EXTRA_TITLE, article.title)
                    putStringArrayListExtra(TTSService.EXTRA_PARAGRAPHS, ArrayList(article.paragraphs))
                }
                ContextCompat.startForegroundService(this@MainActivity, loadIntent)
                bindToService()
                sendServiceAction(TTSService.ACTION_PLAY_PAUSE)
            } catch (e: ArticleFetchException) {
                Toast.makeText(this@MainActivity, e.message, Toast.LENGTH_LONG).show()
                binding.titleText.text = getString(R.string.waiting_for_article)
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, R.string.fetch_failed, Toast.LENGTH_LONG).show()
                binding.titleText.text = getString(R.string.waiting_for_article)
            }
        }
    }

    private fun sendServiceAction(action: String) {
        val intent = Intent(this, TTSService::class.java).setAction(action)
        ContextCompat.startForegroundService(this, intent)
        if (!bound) bindToService()
    }

    private fun bindToService() {
        bindService(Intent(this, TTSService::class.java), connection, Context.BIND_AUTO_CREATE)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ActivityCompat.requestPermissions(
                this, arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 100
            )
        }
    }

    override fun onStart() {
        super.onStart()
        bindToService()
    }

    override fun onStop() {
        super.onStop()
        if (bound) {
            ttsService?.listener = null
            unbindService(connection)
            bound = false
        }
    }

    // TTSStateListener
    override fun onStateChanged(title: String, index: Int, total: Int, isPlaying: Boolean) {
        runOnUiThread {
            binding.titleText.text = title
            adapter.setActiveIndex(index)
            binding.playPauseButton.setImageResource(
                if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
            )
            binding.progressLabel.text = if (total > 0) {
                val paragraphs = ttsService?.getParagraphs() ?: emptyList()
                val remaining = TimeEstimator.remainingLabel(paragraphs, index)
                "Paragraph ${index + 1} of $total · $remaining"
            } else {
                ""
            }
            suppressSeekCallback = true
            binding.progressBar.max = if (total > 0) total - 1 else 0
            binding.progressBar.progress = index
            suppressSeekCallback = false

            if (total > 0) {
                binding.paragraphList.scrollToPosition(index)
            }
        }
    }
}
