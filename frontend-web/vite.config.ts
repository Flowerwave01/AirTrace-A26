import { defineConfig, loadEnv } from 'vite'
import type {ProxyOptions} from 'vite'
import vue from '@vitejs/plugin-vue'
import { fileURLToPath, URL } from 'node:url'
export default defineConfig(({mode}) => {
  const env=loadEnv(mode,process.cwd(),'')
  const target=env.API_PROXY_TARGET || 'http://127.0.0.1:8080'
  const proxy:ProxyOptions={target,changeOrigin:true,timeout:0,proxyTimeout:0,
    configure(proxy){
      proxy.on('proxyReq',(outgoing,incoming)=>{
        // Rebase only this same-origin frontend's Origin when changeOrigin changes
        // Host. This keeps Spring's existing CORS policy intact for preview POSTs.
        try{if(incoming.headers.origin&&new URL(incoming.headers.origin).host===incoming.headers.host)
          outgoing.setHeader('Origin',new URL(target).origin)}catch{/* forward invalid/external origins unchanged */}
      })
      proxy.on('proxyRes',(upstream,request,response)=>{
        if(!request.url?.startsWith('/api/v1/stream'))return
        // Propagate upstream SSE termination; otherwise a development proxy can leave
        // the browser's downstream socket half-open after Java exits.
        upstream.once('aborted',()=>response.destroy())
        upstream.once('close',()=>{if(!response.writableEnded)response.destroy()})
      })
    }
  }
  return {plugins:[vue()],resolve:{alias:[
    {find:/^three$/,replacement:fileURLToPath(new URL('./src/scene/vendor/three/three.module.js',import.meta.url))},
    {find:'three/addons',replacement:fileURLToPath(new URL('./src/scene/vendor/three/addons',import.meta.url))}
  ]},server:{port:5173,strictPort:true,proxy:{'/api':proxy}},preview:{port:4173,strictPort:true,proxy:{'/api':proxy}},
  build:{rollupOptions:{output:{manualChunks(id){if(id.includes('scene/vendor/three'))return 'three-r186';if(id.includes('echarts')||id.includes('zrender'))return 'charts'}}}}}
})
