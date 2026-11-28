<template>
  <div class="page">
    <el-result icon="warning" title="页面不存在" sub-title="你访问的地址没有对应的页面">
      <template #extra>
        <RouterLink to="/patterns"><el-button type="primary">回到图纸广场</el-button></RouterLink>
      </template>
    </el-result>
  </div>
</template>
