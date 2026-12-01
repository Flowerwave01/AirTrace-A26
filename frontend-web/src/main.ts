import { createApp } from 'vue'
import { createPinia } from 'pinia'
import { createRouter,createWebHistory } from 'vue-router'
import App from './App.vue'
import './style.css'
import './workspace-controls.css'
import './typography.css'
const router=createRouter({
 history:createWebHistory(import.meta.env.BASE_URL),
 scrollBehavior(to,_from,saved){
  const position=saved??{top:0}
  const leaving=document.querySelector('#main-content > .workspace-page-leave-active, .analysis-results.analysis-panel-leave-active')
  if(!leaving||matchMedia('(prefers-reduced-motion: reduce)').matches)return position

  // Restore scroll once the outgoing workspace or tab panel has finished fading.
  return new Promise(resolve=>{
   const timeout=window.setTimeout(finish,350)
   function finish(){
    window.clearTimeout(timeout)
    leaving?.removeEventListener('transitionend',afterFade)
    requestAnimationFrame(()=>resolve(router.currentRoute.value===to?position:false))
   }
   function afterFade(event:Event){
    if(event.target===leaving&&(event as TransitionEvent).propertyName==='opacity')finish()
   }
   leaving.addEventListener('transitionend',afterFade)
  })
 },
 routes:[
 {path:'/',redirect:to=>({path:'/overview',query:to.query})},
 {path:'/overview',component:()=>import('./views/OverviewView.vue')},
 {path:'/analysis',component:()=>import('./views/AnalysisView.vue')},
 {path:'/alerts',component:()=>import('./views/AlertsView.vue')},
 {path:'/:pathMatch(.*)*',component:()=>import('./views/NotFoundView.vue')}
]})
createApp(App).use(createPinia()).use(router).mount('#app')
