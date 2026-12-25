package com.jerrylf.inkcal.ui.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jerrylf.inkcal.data.AppContainer
import com.jerrylf.inkcal.data.ConnState
import com.jerrylf.inkcal.data.LoginResult
import com.jerrylf.inkcal.domain.DataSummary
import com.jerrylf.inkcal.domain.DataVersion
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * App 级状态：服务器地址与登录状态。会话内只有一个实例（挂在 Activity 上）。
 */
class AppViewModel(app: Application) : AndroidViewModel(app) {

  private val container = AppContainer.of(app)
  private val repo = container.repository

  private val _state = MutableStateFlow<ConnState>(ConnState.Loading)
  val state: StateFlow<ConnState> = _state.asStateFlow()

  private val _baseUrl = MutableStateFlow("")
  val baseUrl: StateFlow<String> = _baseUrl.asStateFlow()

  private val _busy = MutableStateFlow(false)
  val busy: StateFlow<Boolean> = _busy.asStateFlow()

  private val _loginError = MutableStateFlow<String?>(null)
  val loginError: StateFlow<String?> = _loginError.asStateFlow()

  /** 登录页要能退回改地址，所以用一个开关而不是两个动作。 */
  private val _showServerForm = MutableStateFlow(false)
  val showServerForm: StateFlow<Boolean> = _showServerForm.asStateFlow()

  /** 切服务器后 BmrCache.set(null) 会把 loaded 置 true，待下次进入 Ready 时主动 refresh。 */
  private var pendingBmrRefresh = false

  init {
    viewModelScope.launch {
      _baseUrl.value = repo.savedBaseUrl()
      _state.value = applyProbe(repo.probe())
    }
    // 用着用着会话过期（cron 跑着、服务端重启换了 INKCAL_SECRET）→ 弹回登录页
    viewModelScope.launch {
      repo.unauthorized.collect { expired ->
        if (expired) {
          _loginError.value = null
          _state.value = ConnState.NeedLogin
          repo.acknowledgeUnauthorized()
        }
      }
    }
  }

  fun clearLoginError() {
    _loginError.value = null
  }

  fun saveServer(input: String) {
    viewModelScope.launch {
      _busy.value = true
      _loginError.value = null
      val previousUrl = repo.savedBaseUrl()
      val normalized = repo.saveBaseUrl(input)
      if (normalized == null) {
        _state.value = ConnState.Failed("请填写服务器地址")
      } else {
        val changed = normalized != previousUrl
        _baseUrl.value = normalized
        if (changed) {
          lastDataVersion = null
          _dataSummary.value = null
          container.bmrCache.set(null)
          pendingBmrRefresh = true
          container.serverChangeSignal.bump()
        }
        val result = applyProbe(repo.probe())
        _state.value = result
        // 只有连上或进入登录态才收起地址表单；输错地址连不上时留在表单里方便直接改
        if (result is ConnState.Ready || result is ConnState.NeedLogin) {
          _showServerForm.value = false
        }
      }
      _busy.value = false
    }
  }

  fun login(user: String, password: String) {
    viewModelScope.launch {
      _busy.value = true
      _loginError.value = null
      when (val result = repo.login(user, password)) {
        is LoginResult.Ok -> {
          _state.value = applyProbe(result.state)
        }
        is LoginResult.Error -> {
          _loginError.value = result.message
          _state.value = ConnState.NeedLogin
        }
      }
      _busy.value = false
    }
  }

  fun logout() {
    viewModelScope.launch {
      _busy.value = true
      _loginError.value = null
      lastDataVersion = null
      _dataSummary.value = null
      _state.value = applyProbe(repo.logout())
      _busy.value = false
    }
  }

  fun toggleServerForm() {
    _loginError.value = null
    _showServerForm.value = !_showServerForm.value
  }

  fun retry() {
    viewModelScope.launch {
      _busy.value = true
      _loginError.value = null
      _state.value = applyProbe(repo.probe())
      _busy.value = false
    }
  }

  /**
   * §8.6：取一次数据版本，变了就广播全局刷新。
   *
   * 基线存在 ViewModel 里（不是轮询协程里）：协程在进后台时会被取消，
   * 基线跟着丢的话，回前台第一次轮询只会把「后台期间 cron 写的新版本」记成新基线，
   * 那些记录就再也触发不了刷新了。
   */
  suspend fun checkDataVersion() {
    val version = runCatching { repo.dataVersion() }.getOrNull() ?: return
    _dataSummary.value = DataVersion.summarize(version)
    val previous = lastDataVersion
    lastDataVersion = version
    if (previous != null && previous != version) container.dataSignal.bump()
  }

  /** 上次见到的数据版本；null 表示还没取到过（首次只记基线，不刷）。 */
  private var lastDataVersion: String? = null

  private val _dataSummary = MutableStateFlow<DataSummary?>(null)

  /** 设置页的「数据概况」；每次轮询与连接探测都会刷新，没取到时为 null。 */
  val dataSummary: StateFlow<DataSummary?> = _dataSummary.asStateFlow()

  /** 连接探测同时也是一次版本查询，顺手把概况和轮询基线填上（省掉冷启动重复探测与基线空窗）。 */
  private fun applyProbe(result: ConnState): ConnState {
    if (result is ConnState.Ready) {
      _dataSummary.value = DataVersion.summarize(result.version)
      if (lastDataVersion == null) lastDataVersion = result.version
      if (pendingBmrRefresh) {
        pendingBmrRefresh = false
        viewModelScope.launch { container.bmrCache.refresh() }
      }
    }
    return result
  }
}
