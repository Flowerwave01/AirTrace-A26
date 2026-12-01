<script setup lang="ts">import {statusLabel} from '../utils/format';defineProps<{value?:string|null;label?:string}>()</script>
<template><span class="status-badge" :class="'is-'+(value||'unknown').toLowerCase()"><i aria-hidden="true"></i>{{label||statusLabel(value)}}</span></template>
