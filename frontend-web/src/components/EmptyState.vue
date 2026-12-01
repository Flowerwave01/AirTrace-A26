<script setup lang="ts">import {Database} from 'lucide-vue-next';defineProps<{title?:string;detail?:string}>()</script>
<template><div class="empty-state"><Database :size="25" aria-hidden="true"/><strong>{{title||'暂无数据'}}</strong><p>{{detail||'当前查询未返回记录。可切换站点、调整时间，或在数据接入页明确导入数据。'}}</p><slot/></div></template>
