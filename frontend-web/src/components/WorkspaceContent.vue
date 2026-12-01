<script setup lang="ts">
import {provide,ref,shallowReactive,watch} from 'vue'
import {routeLocationKey,useRouter} from 'vue-router'

const router=useRouter()
const displayedRoute=shallowReactive({...router.currentRoute.value})
const visible=ref(true)
provide(routeLocationKey,displayedRoute)

watch(router.currentRoute,next=>{
  if(visible.value&&(!displayedRoute.matched.length||displayedRoute.matched[0]===next.matched[0])){
    Object.assign(displayedRoute,next)
  }else{
    visible.value=false
  }
})

function showNextWorkspace(){
  // Keep the outgoing scene and charts mounted until the fade is complete.
  Object.assign(displayedRoute,router.currentRoute.value)
  visible.value=true
}
</script>

<template>
  <Transition name="workspace-page" @after-leave="showNextWorkspace">
    <div v-show="visible" class="workspace-view" :inert="!visible"
      :class="{'workspace-view--overview':displayedRoute.matched[0]?.path==='/overview'}">
      <RouterView :route="displayedRoute"/>
    </div>
  </Transition>
</template>

<style scoped>
.workspace-page-leave-active { transition: opacity 150ms ease-in; }
.workspace-page-enter-active { transition: opacity 230ms ease-out; }
.workspace-page-leave-to,
.workspace-page-enter-from { opacity: 0; }
.workspace-view--overview { height: 100%; }
@media (prefers-reduced-motion: reduce) {
  .workspace-page-enter-active,
  .workspace-page-leave-active { transition: none; }
}
</style>
