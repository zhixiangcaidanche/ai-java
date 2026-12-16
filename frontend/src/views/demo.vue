<template>
    <div ref="threeContainerDemo" class="three-container-demo"></div>
</template>
<script setup>
import { ref, onMounted, onUnmounted } from 'vue'
import * as THREE from 'three'
import { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js'

const threeContainerDemo = ref(null)
let scene, renderer, camera, controls

onMounted(() => {

    // 一、场景  
    // 1. 创建3D场景对象Scene, 并设置背景颜色为黑色
    scene = new THREE.Scene()
    scene.background = new THREE.Color(0x000000)

    // AxesHelper：辅助观察的坐标系
    const axesHelper = new THREE.AxesHelper(150);
    scene.add(axesHelper);


    // 2. 创建长方体几何对象Geometry, 并设置长宽高为100,
    const geometry = new THREE.BoxGeometry(100, 100, 100)

    // 3. 创建材质对象Material,使用基础网格材质MeshBasicMaterial， 并设置颜色为绿色
    //    const material = new THREE.MeshBasicMaterial({ color: 0x00ff00, opacity: 0.3, transparent: true })
    const material = new THREE.MeshLambertMaterial({ color: 0xffffff, opacity: 1, transparent: true })

    // 4. 创建网格对象Mesh, 并设置位置为(0, 0, 0), 并添加到场景中
    const mesh = new THREE.Mesh(geometry, material)
    mesh.position.set(0, 0, 0)
    scene.add(mesh)

    // 二、相机  
    // 创建透视相机对象PerspectiveCamera, 并设置位置为(200, 200, 200), 并将相机指向网格对象Mesh, 并添加到场景中
    camera = new THREE.PerspectiveCamera(75, threeContainerDemo.value.clientWidth / threeContainerDemo.value.clientHeight, 0.1, 1000)
    camera.position.set(300, 300, 300)
    camera.lookAt(mesh.position)

    // 三、渲染器  
    // 创建WebGL渲染器对象WebGLRenderer, 并设置抗锯齿为true
    renderer = new THREE.WebGLRenderer({ antialias: true })
    renderer.setSize(threeContainerDemo.value.clientWidth, threeContainerDemo.value.clientHeight)
    renderer.render(scene, camera)
    threeContainerDemo.value.appendChild(renderer.domElement)

    // 四、渲染循环
    // 添加轨道控制,鼠标按住在几何体上,可以旋转几何体
    controls = new OrbitControls(camera, renderer.domElement)
    controls.enableDamping = true

    //五、光源
    // 创建环境光AmbientLight, 并设置颜色为白色, 并添加到场景中
    const ambientLight = new THREE.AmbientLight(0xff0000, 1)
    scene.add(ambientLight)

    // 创建点光源PointLight, 并设置颜色为白色, 并添加到场景中
    const pointLight = new THREE.PointLight(0xff0000, 1)
    pointLight.position.set(100, 0, 0)
    scene.add(pointLight)

    function animate() {
        requestAnimationFrame(animate)
        mesh.rotation.x += 0.01
        mesh.rotation.y += 0.01
        controls.update()
        renderer.render(scene, camera)
    }
    animate()

})
</script>
<style scoped>
.three-container-demo {
    width: 100vw;
    height: 100vh;
}
</style>