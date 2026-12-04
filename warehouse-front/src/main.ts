import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import 'element-plus/dist/index.css'
import zhCn from 'element-plus/es/locale/lang/zh-cn'

// 只导入项目中实际使用的图标
import {
  Plus,
  Delete,
  Search,
  Refresh,
  Close,
  Edit,
  Download,
  ShoppingCart,
  TrendCharts,
  User,
  Lock,
  SwitchButton,
  HomeFilled,
  Clock,
  Location,
  ChatDotSquare,
  Check,
  Upload,
  FolderOpened,
  Coin,
  // v1.8.26「从快照恢复」卡片标题图标（回退箭头，语义贴合"恢复到某个时间点"）
  RefreshLeft
} from '@element-plus/icons-vue'

import App from './App.vue'
import router from './router'

// 引入全局自定义样式
import './styles/index.scss'

const app = createApp(App)

app.use(createPinia())
app.use(router)
app.use(ElementPlus, { locale: zhCn })

// 只注册项目中实际使用的图标（从 1000+ 减少到 19 个）
const icons = {
  Plus,
  Delete,
  Search,
  Refresh,
  Close,
  Edit,
  Download,
  ShoppingCart,
  TrendCharts,
  User,
  Lock,
  SwitchButton,
  HomeFilled,
  Clock,
  Location,
  ChatDotSquare,
  Check,
  Upload,
  FolderOpened,
  Coin,
  RefreshLeft
}

for (const [key, component] of Object.entries(icons)) {
  app.component(key, component)
}

app.mount('#app')
