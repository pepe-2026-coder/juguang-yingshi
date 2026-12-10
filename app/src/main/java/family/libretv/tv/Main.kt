package family.libretv.tv

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.launch

/** 声明默认空间容器；UI 仍由 Java Views 的 setContentView 承载。 */
fun mainApp(scope: SpatialAppScope) = with(scope) {
    DefaultWindowContainer { }
}

/** 供 Java 侧 Application 调用的入口注册。 */
fun Application.registerSpatialContainer() {
    launch(::mainApp)
}
